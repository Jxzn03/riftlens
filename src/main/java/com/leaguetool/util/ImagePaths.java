package com.leaguetool.util;

/** Pfade der Bilder, wie der eigene Server sie ausliefert. */
public final class ImagePaths {

    private ImagePaths() {
    }

    /** Bild eines Patches, z. B. Champion-, Item- oder Profil-Icon. */
    public static String patchIcon(String patch, String group, String file) {
        return "/img/" + patch + "/" + group + "/" + file;
    }
}
