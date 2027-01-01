package com.bypasscharge.xposed;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 极简 dex 扫描器：只解析字符串池，找形如 "Lxxx/yyy;" 的类描述符。
 * 不依赖 DexKit / 反射，纯 Java，几十行。
 */
public final class DexScanner {

    private static final int MAX_DEX_BYTES = 96 * 1024 * 1024;

    private DexScanner() {
    }

    public static Set<String> findClasses(String apkPath, String[] keywords) {
        Set<String> out = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(apkPath)) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (!n.startsWith("classes") || !n.endsWith(".dex")) continue;
                if (e.getSize() > MAX_DEX_BYTES) continue;
                try (InputStream in = zip.getInputStream(e)) {
                    byte[] buf = in.readAllBytes();
                    scan(buf, keywords, out);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void scan(byte[] d, String[] keywords, Set<String> out) {
        if (d == null || d.length < 0x70) return;
        int stringIdsSize = le32(d, 56);
        int stringIdsOff = le32(d, 60);
        if (stringIdsSize <= 0 || stringIdsOff <= 0) return;
        if (stringIdsOff + stringIdsSize * 4 > d.length) return;

        for (int i = 0; i < stringIdsSize; i++) {
            int off = le32(d, stringIdsOff + i * 4);
            if (off <= 0 || off >= d.length) continue;
            int p = off;
            // uleb128: utf16_size
            int guard = 0;
            while (p < d.length && (d[p] & 0x80) != 0 && guard++ < 5) p++;
            p++;
            int start = p;
            while (p < d.length && d[p] != 0) p++;
            if (p <= start) continue;
            int len = p - start;
            if (len < 4 || d[start] != 'L' || d[p - 1] != ';') continue;
            String s = new String(d, start, len, StandardCharsets.UTF_8);
            for (String k : keywords) {
                if (s.contains(k)) {
                    out.add(s.substring(1, s.length() - 1).replace('/', '.'));
                    break;
                }
            }
        }
    }

    private static int le32(byte[] d, int o) {
        return (d[o] & 0xff) | ((d[o + 1] & 0xff) << 8) | ((d[o + 2] & 0xff) << 16) | ((d[o + 3] & 0xff) << 24);
    }
}
