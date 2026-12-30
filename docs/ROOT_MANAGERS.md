# Root managers

OmniCompanion works with any root manager that grants `su` to the app. Root tools need no extra in-app toggle beyond the manager grant.

| Manager | Package | su path |
|---|---|---|
| Magisk | com.topjohnwu.magisk | resolved via PATH (often /system/bin/su, /product/bin/su, /debug_ramdisk/su) |
| Magisk Alpha | io.github.vvb2060.magisk | resolved via PATH |
| Kitsune Mask | io.github.huskydg.magisk | resolved via PATH |
| KernelSU | me.weishu.kernelsu | /data/adb/ksu/bin/su |
| KernelSU Next | com.rifsxd.ksunext | /data/adb/ksu/bin/su |
| SukiSU | com.sukisu.ultra, com.sukisu.nova (+ .pr builds) | /data/adb/ksu/bin/su |
| APatch | me.bmax.apatch | /system/bin/su or /system/bin/kp (default; configurable in /data/adb/ap/su_path) |
| FinaSU | me.yuki.fina | which su |

Detection: try `su -c id -u` == 0 across candidate paths, and identify the manager by its package name. Root tools work when the manager grants su.

## LSPosed

LSPosed (zygisk_lsposed) is detected via root and reported by the read-only MCP tool `lsposed_status`. `lsposed_status` returns the LSPosed version, daemon dir, and module list. Detection reads /data/adb/modules/zygisk_lsposed/module.prop through su. The app itself has no Xposed hooks or signature checks, so it runs alongside LSPosed 2.x and LSPatch-patched builds.