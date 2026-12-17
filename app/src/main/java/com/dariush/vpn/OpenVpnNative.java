package com.dariush.vpn;

/**
 * Thin JNI entry point for the pinned OpenVPN 3 Core build.
 *
 * Profile validation is native parsing only; it does not establish a VPN tunnel.
 */
public final class OpenVpnNative {
    private static final boolean AVAILABLE;

    static {
        boolean loaded;
        try {
            System.loadLibrary("dariush_openvpn3_core");
            loaded = true;
        } catch (UnsatisfiedLinkError error) {
            loaded = false;
        }
        AVAILABLE = loaded;
    }

    private OpenVpnNative() {}

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static String coreVersion() {
        if (!AVAILABLE) return "OpenVPN Core native library is not packaged";
        return nativeCoreVersion();
    }

    public static String validateProfile(String profile) {
        if (!AVAILABLE) return "OpenVPN Core native library is not packaged";
        if (profile == null || profile.trim().isEmpty()) return "پروفایل خالی است";
        return nativeValidateProfile(profile);
    }

    private static native String nativeCoreVersion();
    private static native String nativeValidateProfile(String profile);
}
