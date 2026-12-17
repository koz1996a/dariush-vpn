package com.dariush.vpn;

/** JNI facade for the OpenVPN 3 client engine. */
public final class OpenVpnNative {
    private static final boolean AVAILABLE;
    static {
        boolean loaded;
        try { System.loadLibrary("dariush_openvpn3_core"); loaded = true; }
        catch (UnsatisfiedLinkError error) { loaded = false; }
        AVAILABLE = loaded;
    }
    private OpenVpnNative() {}
    public static boolean isAvailable() { return AVAILABLE; }
    public static String coreVersion() { return AVAILABLE ? nativeCoreVersion() : "OpenVPN Core native library is not packaged"; }
    public static String validateProfile(String profile) {
        if (!AVAILABLE) return "کتابخانه OpenVPN در APK موجود نیست";
        if (profile == null || profile.trim().isEmpty()) return "پروفایل خالی است";
        return nativeValidateProfile(profile);
    }
    public static String start(String profile, DariushVpnService service, String username, String password) {
        if (!AVAILABLE) return "کتابخانه OpenVPN در APK موجود نیست";
        if (profile == null || profile.trim().isEmpty()) return "پروفایل خالی است";
        return nativeStart(profile, service, username == null ? "" : username, password == null ? "" : password);
    }
    public static void stop() { if (AVAILABLE) nativeStop(); }
    private static native String nativeCoreVersion();
    private static native String nativeValidateProfile(String profile);
    private static native String nativeStart(String profile, DariushVpnService service, String username, String password);
    private static native void nativeStop();
}
