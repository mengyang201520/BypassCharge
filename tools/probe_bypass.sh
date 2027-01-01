#!/usr/bin/env bash
# 在 Find X6 Pro (PGEM10) 上探测旁路充电节点是否可用。
# 用法：
#   ./probe_bypass.sh            # 只读探测，不改任何状态
#   ./probe_bypass.sh --test     # 做一次可逆开关测试（写 0 → 观察 → 写 1 恢复）
set -u

ADB="${ADB:-adb}"
SU="${SU:-su}"
NODES=(
  "/sys/devices/virtual/oplus_chg/battery/mmi_charging_enable"
  "/sys/class/oplus_chg/battery/mmi_charging_enable"
  "/sys/devices/virtual/oplus_chg/battery/charging_enable"
)

say() { printf '%s\n' "$*"; }
sh_() { $ADB shell "$@" 2>/dev/null | tr -d '\r'; }
suroot() { $ADB shell "$SU -c '$*'" 2>/dev/null | tr -d '\r'; }

say "== 设备 =="
$ADB devices | sed -n '1,3p'
MODEL=$(sh_ getprop ro.product.model)
BUILD=$(sh_ getprop ro.build.display.id)
say "model=$MODEL  build=$BUILD"
say "android=$(sh_ getprop ro.build.version.release)  sdk=$(sh_ getprop ro.build.version.sdk)"

say ""
say "== root =="
ID=$(suroot id)
if printf '%s' "$ID" | grep -q 'uid=0'; then
  say "root: OK ($ID)"
else
  say "root: 不可用（需要 Magisk / KernelSU 授权，后续读写节点会失败）"
fi

say ""
say "== 候选节点 =="
NODE=""
for n in "${NODES[@]}"; do
  if suroot "test -e $n && echo yes" | grep -q yes; then
    val=$(suroot "cat $n")
    say "存在  $n  = $val"
    [ -z "$NODE" ] && NODE="$n"
  else
    say "缺失  $n"
  fi
done

if [ -z "$NODE" ]; then
  say ""
  say "!! 没有找到旁路节点。列出 oplus_chg 目录看是否有别的名字："
  suroot "ls /sys/devices/virtual/oplus_chg/battery 2>/dev/null" | head -40
  say ""
  say "结论：这台机器/内核没有暴露旁路控制节点，本方案无法生效。"
  exit 1
fi
say ""
say "-> 使用节点：$NODE"

say ""
say "== 电池与充电状态 =="
sh_ dumpsys battery | grep -E 'AC powered|USB powered|Wireless powered|status:|level:|temperature:|voltage:|current now:' || true
say ""
say "温度/电流原始值："
suroot "cat /sys/class/power_supply/battery/temp 2>/dev/null; cat /sys/class/power_supply/battery/current_now 2>/dev/null"

if [ "${1:-}" != "--test" ]; then
  say ""
  say "只读探测完成。加 --test 做一次可逆开关测试（约 25 秒）。"
  exit 0
fi

say ""
say "== 可逆开关测试 =="
say "写 0（旁路）..."
suroot "echo 0 > $NODE"
sleep 2
say "回读 = $(suroot "cat $NODE")"

say ""
say "观察 18 秒（每 6 秒一次）："
for i in 1 2 3; do
  say "--- t=$((i*6))s ---"
  say "capacity=$(suroot "cat /sys/class/power_supply/battery/capacity") \
temp=$(suroot "cat /sys/class/power_supply/battery/temp") \
current_now=$(suroot "cat /sys/class/power_supply/battery/current_now")"
  sh_ dumpsys battery | grep -E 'status:|AC powered' | tr '\n' ' '
  say ""
  sleep 6
done

say ""
say "写 1（恢复正常充电）..."
suroot "echo 1 > $NODE"
sleep 2
say "回读 = $(suroot "cat $NODE")"
say ""
say "判读标准："
say "  · 写 0 后 current_now 明显变小（趋近 0 甚至为负），电量基本不涨 → 旁路真实生效"
say "  · 写 0 后仍在正常大电流充电 → 该节点在本机含义不同，不可用，请勿在模块里开启"
