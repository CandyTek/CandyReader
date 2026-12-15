package com.rc.updater;

import java.util.ArrayList;
import java.util.List;

/** Only names produced by this build family are eligible. An unrecognised suffix is never another ABI. */
final class Catalog {
    static final String[] EDITIONS = {"lite", "adblock", "all", "ocr", "chineseocr", "translate",
            "adblock_ocr", "adblock_chineseocr", "adblock_translate", "ocr_translate",
            "chineseocr_translate", "adblock_ocr_translate"};

    static String arch(String abi) {
        switch (abi) {
            case "arm64-v8a": return "arm64";
            case "armeabi-v7a": return "arm32";
            case "x86": case "x86_64": return abi;
            default: return null;
        }
    }

    static String name(String prefix, String edition, String arch) {
        return prefix + ("lite".equals(edition) ? "" : "_" + edition)
                + ("universal".equals(arch) ? "" : "_" + arch) + ".apk";
    }

    static List<String> architectures(String[] supported) {
        List<String> result = new ArrayList<>();
        for (String abi : supported) {
            String arch = arch(abi);
            if (arch != null && !result.contains(arch)) result.add(arch);
        }
        result.add("universal");
        return result;
    }
}
