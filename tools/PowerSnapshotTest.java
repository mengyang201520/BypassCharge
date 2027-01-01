import com.bypasscharge.core.PowerSnapshot;
import java.util.*;

public class T {
    static int fails = 0;
    static void ok(String name, boolean c) {
        if (!c) { fails++; System.out.println("FAIL " + name); }
        else System.out.println("pass " + name);
    }
    static boolean near(double a, double b) { return Math.abs(a - b) < 0.02; }

    static Map<String,Long> raw(String... kv) {
        StringBuilder sb = new StringBuilder();
        for (String s : kv) sb.append(s).append('\n');
        return PowerSnapshot.parse(sb.toString());
    }

    public static void main(String[] a) {
        // 1 标准充电（µV/µA）
        PowerSnapshot.Reading r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4380000",
            "/sys/class/power_supply/battery/current_now=-1500000",
            "/sys/class/power_supply/usb/voltage_now=5000000",
            "/sys/class/power_supply/usb/current_now=2000000"));
        ok("1 battW", near(r.battW, -6.57));
        ok("1 adapterW", near(r.adapterW, 10.0));
        ok("1 systemW", near(r.systemW, 16.57));
        ok("1 srcs", r.battSrc.equals("battery") && r.adapterSrc.equals("usb"));

        // 2 旁路（电池 ~0）
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4303000",
            "/sys/class/power_supply/battery/current_now=-20000",
            "/sys/class/power_supply/usb/voltage_now=5000000",
            "/sys/class/power_supply/usb/current_now=2400000"));
        ok("2 battW ~ -0.086", near(r.battW, -0.08606));
        ok("2 adapter 12W", near(r.adapterW, 12.0));

        // 3 没有 usb 节点
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4200000",
            "/sys/class/power_supply/battery/current_now=1000000"));
        ok("3 battery only", near(r.battW, 4.2) && Double.isNaN(r.adapterW) && Double.isNaN(r.systemW));

        // 4 mV / mA 内核
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4350",
            "/sys/class/power_supply/battery/current_now=1200",
            "/sys/class/power_supply/usb/voltage_now=5000",
            "/sys/class/power_supply/usb/current_now=2000"));
        ok("4 mV/mA batt 5.22W", near(r.battW, 5.22));
        ok("4 adapter 10W", near(r.adapterW, 10.0));

        // 5 只有电流
        r = PowerSnapshot.compute(raw("/sys/class/power_supply/battery/current_now=1000000"));
        ok("5 current only", near(r.battA, 1.0) && Double.isNaN(r.battW));

        // 6 只有 power 节点（µW）
        r = PowerSnapshot.compute(raw("/sys/class/power_supply/battery/power_now=6570000"));
        ok("6 power only 6.57W", near(r.battW, 6.57));

        // 7 干扰节点：优先 _now
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4380000",
            "/sys/class/power_supply/battery/voltage_avg=3000000",
            "/sys/class/power_supply/battery/current_now=1000000",
            "/sys/class/power_supply/battery/current_limit=3000000"));
        ok("7 prefer _now", near(r.battW, 4.38));

        // 8 空输入
        r = PowerSnapshot.compute(raw());
        ok("8 empty safe", Double.isNaN(r.battW) && Double.isNaN(r.adapterW));

        // 9 无线充节点不该当适配器（wireless 在候选最后）
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=4000000",
            "/sys/class/power_supply/battery/current_now=500000",
            "/sys/class/power_supply/wireless/voltage_now=10000000",
            "/sys/class/power_supply/wireless/current_now=1000000"));
        ok("9 wireless adapter", near(r.adapterW, 10.0));

        // 10 放电状态（未插电，负电流 = 流出电池）
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/voltage_now=3900000",
            "/sys/class/power_supply/battery/current_now=-800000"));
        ok("10 discharge system", near(r.systemW, 3.12));

        // 11 脏数据 / 非数字
        Map<String,Long> m = PowerSnapshot.parse("garbage\n/sys/x/voltage_now=abc\n/sys/y/voltage_now=4200000");
        r = PowerSnapshot.compute(m);
        ok("11 dirty parse", Double.isNaN(r.battW));

        // 12 真机原始快照（Find X6 Pro / ColorOS 17，充电中）：
        //    battery/current_now=-75 单位 mA 且负=充电；adapter_power=2500 是定格限流不能用；
        //    usb/current_now=453000µA × 4.836V = 2.1907W
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/current_now=-75",
            "/sys/class/power_supply/battery/voltage_now=4180000",
            "/sys/class/power_supply/battery/power_now=0",
            "/sys/class/power_supply/usb/current_now=453000",
            "/sys/class/power_supply/usb/voltage_now=4836000",
            "/sys/class/oplus_chg/battery/bcc_current=1200",
            "/sys/class/oplus_chg/battery/sub_current=0",
            "/sys/class/oplus_chg/battery/ppschg_power=0",
            "/sys/class/oplus_chg/common/adapter_power=2500",
            "/sys/class/oplus_chg/common/cpa_power=2500",
            "/sys/class/oplus_chg/common/device_power=100000"));
        ok("12 oplus battA +0.075A (mA, inverted)", Math.abs(r.battA - 0.075) < 1e-9);
        ok("12 oplus battW +0.3135W", Math.abs(r.battW - 0.075 * 4.18) < 0.001);
        ok("12 adapter from usb VBUS ~2.19W", near(r.adapterW, 2.1907));
        ok("12 system ~1.877W", Math.abs(r.systemW - (2.1907 - 0.3135)) < 0.01);
        ok("12 src battery / usb", r.battSrc.equals("battery") && r.adapterSrc.equals("usb"));

        // 13 仅厂商目录（没有标准 battery/usb）时不能把 bcc_current 当电流、adapter_power 当实时功率
        r = PowerSnapshot.compute(raw(
            "/sys/class/oplus_chg/battery/bcc_current=1200",
            "/sys/class/oplus_chg/battery/ppschg_power=0",
            "/sys/class/oplus_chg/common/adapter_power=2500"));
        ok("13 vendor bogus ignored", Double.isNaN(r.battA) && Double.isNaN(r.battW) && Double.isNaN(r.adapterW));

        // 14 真机旁路中快照：current_now=+15mA（正=放电）→ 电池 ~ -0.062W；usb 212mA×4.843V≈1.027W
        r = PowerSnapshot.compute(raw(
            "/sys/class/power_supply/battery/current_now=15",
            "/sys/class/power_supply/battery/voltage_now=4125000",
            "/sys/class/power_supply/usb/current_now=212000",
            "/sys/class/power_supply/usb/voltage_now=4843000",
            "/sys/class/oplus_chg/common/adapter_power=2500",
            "/sys/class/oplus_chg/common/device_power=100000"));
        ok("14 bypass battW ~ -0.0619W", Math.abs(r.battW - (-0.015 * 4.125)) < 0.001);
        ok("14 bypass adapter ~1.027W", near(r.adapterW, 1.0267));
        ok("14 bypass system ~1.089W", Math.abs(r.systemW - (1.0267 + 0.061875)) < 0.01);

        System.out.println(fails == 0 ? "ALL PASS" : (fails + " FAILURES"));
        System.exit(fails == 0 ? 0 : 1);
    }
}
