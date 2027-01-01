package com.bypasscharge.core;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 纯 Java 的 sysfs 功率解析（不依赖 Android，方便在 PC 上单测）。
 *
 * 1.5.1 真机实测（Find X6 Pro / ColorOS 17，Oplus 充电驱动）：
 *
 *   /sys/class/power_supply/battery/current_now  单位 mA，且符号与 Linux 标准相反：
 *                                                负 = 流入电池（充电），正 = 流出（放电）
 *                                                （与 Oplus BatteryService 的 "Battery current" 数值一致；
 *                                                 例：-112 → 充电 112mA，旁路时 +15 → 放电 15mA）
 *   /sys/class/power_supply/battery/voltage_now  单位 µV（4.141V = 4141000）
 *   /sys/class/power_supply/usb/current_now      单位 µA（0.453A = 453000）
 *   /sys/class/power_supply/usb/voltage_now      单位 µV
 *   /sys/class/oplus_chg/common/adapter_power    不是实时功率，是输入限流 500mA×5V=2500mW 的定格值，
 *                                                旁路开/关都不变 → 不能拿来做适配器实时功率
 *
 * 其它内核（标准 Linux power_supply，µV/µA，正=充电）保持旧规则。
 * 通过是否存在 `/sys/class/oplus_chg/common/...` 节点来识别 Oplus 充电驱动。
 */
public final class PowerSnapshot {

    public static final class Reading {
        public double battW = Double.NaN;
        public double adapterW = Double.NaN;
        public double systemW = Double.NaN;
        public double battA = Double.NaN;
        public double battV = Double.NaN;
        public double adapterA = Double.NaN;
        public double adapterV = Double.NaN;
        public String battSrc = "";
        public String adapterSrc = "";
    }

    private PowerSnapshot() {
    }

    public static Map<String, Long> parse(String raw) {
        Map<String, Long> out = new HashMap<>();
        if (raw == null) return out;
        for (String line : raw.split("\\n")) {
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String path = line.substring(0, i).trim();
            String val = line.substring(i + 1).trim();
            try {
                out.put(path, Long.parseLong(val));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 一个目录下的叶子节点：basename(小写) -> 值 */
    private static final class Dir {
        final String path;
        final Map<String, Long> leaf = new LinkedHashMap<>();

        Dir(String path) {
            this.path = path;
        }

        String name() {
            int i = path.lastIndexOf('/');
            return i >= 0 ? path.substring(i + 1) : path;
        }
    }

    private static Map<String, Dir> group(Map<String, Long> vals) {
        Map<String, Dir> dirs = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : vals.entrySet()) {
            String path = e.getKey();
            int slash = path.lastIndexOf('/');
            if (slash <= 0) continue;
            String dirPath = path.substring(0, slash);
            String base = path.substring(slash + 1).toLowerCase();
            Dir d = dirs.get(dirPath);
            if (d == null) {
                d = new Dir(dirPath);
                dirs.put(dirPath, d);
            }
            d.leaf.put(base, e.getValue());
        }
        return dirs;
    }

    public static Reading compute(Map<String, Long> vals) {
        Reading r = new Reading();
        if (vals == null || vals.isEmpty()) return r;
        Map<String, Dir> dirs = group(vals);

        // 是否 Oplus 充电驱动（有 oplus_chg/common 节点）
        boolean oplus = false;
        for (Dir d : dirs.values()) {
            if (d.path.toLowerCase().contains("/oplus_chg/common")) {
                oplus = true;
                break;
            }
        }

        // ---------------- 电池 ----------------
        Dir batt = null;
        // 1) 标准 power_supply/battery
        for (Dir d : dirs.values()) {
            String low = d.path.toLowerCase();
            if (low.endsWith("/power_supply/battery")) {
                batt = d;
                break;
            }
        }
        // 2) 其它非厂商的 battery 目录
        if (batt == null) {
            for (Dir d : dirs.values()) {
                String low = d.path.toLowerCase();
                if (low.endsWith("/battery") && !low.contains("oplus_chg")) {
                    batt = d;
                    break;
                }
            }
        }
        // 3) 厂商目录兜底（过滤掉非实时节点）
        if (batt == null) {
            for (Dir d : dirs.values()) {
                if (d.path.toLowerCase().endsWith("/battery")) {
                    batt = d;
                    break;
                }
            }
        }
        if (batt != null) {
            r.battSrc = batt.name();
            boolean vendor = batt.path.toLowerCase().contains("oplus_chg");
            Long vRaw = pickVoltage(batt.leaf);
            Long cRaw = vendor ? null : pickCurrent(batt.leaf);
            double v = volts(vRaw);
            double a = Double.NaN;
            if (cRaw != null) {
                if (oplus) {
                    // Oplus：current_now 单位 mA，负值 = 充电，取反后统一成“正=流入电池”
                    a = -cRaw / 1000.0;
                } else {
                    double div = voltDiv(vRaw);
                    if (div > 0) {
                        a = cRaw / div;   // 标准：与电压同进位（µV/µA 或 mV/mA）
                    } else {
                        double abs = Math.abs(cRaw);
                        a = abs >= 10000 ? cRaw / 1e6 : (abs >= 10 ? cRaw / 1e3 : cRaw);
                    }
                }
            } else if (vRaw == null && cRaw != null) {
                a = cRaw / 1e3;
            }
            r.battV = v;
            r.battA = a;
            if (!Double.isNaN(v) && !Double.isNaN(a)) {
                r.battW = v * a;
            } else {
                Long pRaw = pickPower(batt.leaf, vendor);
                if (pRaw != null) r.battW = powerWatts(pRaw);
            }
        }

        // ---------------- 适配器（USB VBUS 实测 V×I；不使用定格值 adapter_power） ----------------
        Dir adapterDir = null;
        String[] pref = {"usb", "charger", "pc_port", "vbus", "main", "input", "wireless"};
        for (String key : pref) {
            for (Dir d : dirs.values()) {
                if (d == batt) continue;
                String low = d.path.toLowerCase();
                if (low.endsWith("/" + key) && !low.contains("oplus_chg")) {
                    if (pickVoltage(d.leaf) != null && pickCurrent(d.leaf) != null) {
                        adapterDir = d;
                        break;
                    }
                }
            }
            if (adapterDir != null) break;
        }
        if (adapterDir != null) {
            Long av = pickVoltage(adapterDir.leaf);
            Long ac = pickCurrent(adapterDir.leaf);
            double vv = volts(av);
            double div = voltDiv(av);
            double aa = Double.NaN;
            if (ac != null) {
                if (oplus) {
                    aa = ac / 1e6;          // Oplus 的 usb/current_now 仍是标准 µA
                } else if (div > 0) {
                    aa = ac / div;
                }
            }
            r.adapterV = vv;
            r.adapterA = aa;
            if (!Double.isNaN(vv) && !Double.isNaN(aa)) {
                r.adapterW = vv * aa;
            }
            r.adapterSrc = adapterDir.name();
        }

        // ---------------- 系统 ----------------
        if (!Double.isNaN(r.adapterW) && !Double.isNaN(r.battW)) {
            r.systemW = r.adapterW - r.battW;
        } else if (!Double.isNaN(r.battW) && r.battW < 0) {
            r.systemW = -r.battW;
        }
        return r;
    }

    /** 选电压：voltage_now 优先，忽略 max/min/ocv 之类非实时值。 */
    private static Long pickVoltage(Map<String, Long> leaf) {
        Long now = leaf.get("voltage_now");
        if (now != null) return now;
        Long best = null;
        boolean bestNow = false;
        for (Map.Entry<String, Long> e : leaf.entrySet()) {
            String k = e.getKey();
            if (!k.contains("voltage")) continue;
            if (k.contains("max") || k.contains("min") || k.contains("ocv") || k.contains("boot")) continue;
            boolean n = k.endsWith("_now");
            if (best == null || (n && !bestNow)) {
                best = e.getValue();
                bestNow = n;
            }
        }
        return best;
    }

    /** 选电流：current_now 优先，忽略 bcc/sub/limit/input/max 等非实时值。 */
    private static Long pickCurrent(Map<String, Long> leaf) {
        Long now = leaf.get("current_now");
        if (now != null) return now;
        Long best = null;
        boolean bestNow = false;
        for (Map.Entry<String, Long> e : leaf.entrySet()) {
            String k = e.getKey();
            if (!k.contains("current")) continue;
            if (k.contains("bcc") || k.contains("sub_") || k.contains("limit")
                    || k.contains("max") || k.contains("input") || k.contains("svooc")) continue;
            boolean n = k.endsWith("_now");
            if (best == null || (n && !bestNow)) {
                best = e.getValue();
                bestNow = n;
            }
        }
        return best;
    }

    private static Long pickPower(Map<String, Long> leaf, boolean vendor) {
        Long now = leaf.get("power_now");
        if (now != null && now != 0) return now;
        for (Map.Entry<String, Long> e : leaf.entrySet()) {
            String k = e.getKey();
            if (!k.contains("power") && !k.contains("watt")) continue;
            if (k.contains("max") || k.contains("limit")) continue;
            if (vendor && k.contains("ppschg")) continue;
            if (e.getValue() != 0) return e.getValue();
        }
        return now != null ? now : null;
    }

    /** 电压换算成 V；缺省 NaN。 */
    private static double volts(Long vRaw) {
        if (vRaw == null) return Double.NaN;
        double abs = Math.abs(vRaw);
        if (abs >= 100000) return vRaw / 1e6;   // µV
        if (abs >= 2000) return vRaw / 1e3;     // mV
        return vRaw;                             // V
    }

    /** 标准内核里电流与电压同进位，返回对应除数（1e6 / 1e3 / 1）；无电压返回 -1。 */
    private static double voltDiv(Long vRaw) {
        if (vRaw == null) return -1;
        double abs = Math.abs(vRaw);
        if (abs >= 100000) return 1e6;
        if (abs >= 2000) return 1e3;
        return 1;
    }

    private static double powerWatts(long p) {
        double abs = Math.abs(p);
        if (abs >= 100000) return p / 1e6;
        if (abs >= 2000) return p / 1e3;
        return p;
    }
}
