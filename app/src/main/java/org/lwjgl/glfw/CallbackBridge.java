package org.lwjgl.glfw;

/**
 * Kelas sisi Android (ART) yang dicari oleh libpojavexec.so milik PojavLauncher.
 *
 * libpojavexec.so (diimpor dari APK PojavLauncher resmi, lihat
 * PojavRuntimeInstaller.importPojavApk) saat dimuat memanggil JNI_OnLoad,
 * lalu mencari kelas ini lewat FindClass dan mendaftarkan fungsi input
 * (nativeSendKey, nativeSendKey, nativeSendCursorPos, ...) ke method native
 * di bawah. Tanpa kelas ini JNI_OnLoad gagal dan input tidak bisa dikirim.
 *
 * Kelas ini hanya dipakai di sisi ART (aplikasi). Di sisi JVM Minecraft,
 * kelas bernama sama berasal dari lwjgl-glfw-classes.jar milik Pojav yang
 * ada di classpath JVM — keduanya tidak pernah bertemu.
 */
public final class CallbackBridge {
    private CallbackBridge() {
    }

    public static final int CLIPBOARD_COPY = 2000;
    public static final int CLIPBOARD_PASTE = 2001;
    public static final int CLIPBOARD_OPEN = 2002;

    public static volatile int windowWidth = 0;
    public static volatile int windowHeight = 0;

    /** Clipboard sederhana di memori; null tidak pernah dikembalikan ke native. */
    private static volatile String sClipboard = "";

    /** Dipanggil dari native (libpojavexec) lewat ART saat JVM meminta clipboard. */
    @SuppressWarnings("unused")
    public static String accessAndroidClipboard(int type, String copy) {
        if (type == CLIPBOARD_COPY) {
            if (copy != null) sClipboard = copy;
            return copy != null ? copy : "";
        }
        return sClipboard;
    }

    /**
     * Diperlukan dlopen libaxelbridge (handSurfaceToLwjgl) saat memilih
     * kandidat pertama. Disimpan saja; pencarian berikutnya tetap mencoba
     * kandidat lain bila method ini tidak ada di build lain.
     */
    @SuppressWarnings("unused")
    public static volatile android.view.Surface nativeSurfaceRef = null;

    @SuppressWarnings("unused")
    public static void setNativeSurface(android.view.Surface surface) {
        nativeSurfaceRef = surface;
    }

    @SuppressWarnings("unused")
    public static void setSurface(android.view.Surface surface) {
        nativeSurfaceRef = surface;
    }

    /** Dipanggil dari native saat status grab kursor berubah. */
    @SuppressWarnings("unused")
    public static void onGrabStateChanged(boolean grabbing) {
    }

    /** Dipanggil dari native saat input gamepad langsung diaktifkan. */
    @SuppressWarnings("unused")
    public static void onDirectInputEnable() {
    }

    // Method native yang didaftarkan libpojavexec lewat RegisterNatives
    // (nama dan tanda tangan harus sama persis dengan input_bridge_v3.c).
    private static native void nativeSetUseInputStackQueue(boolean useStackQueue);
    private static native boolean nativeSendChar(char codepoint);
    private static native boolean nativeSendCharMods(char codepoint, int mods);
    private static native void nativeSendKey(int key, int scancode, int action, int mods);
    private static native void nativeSendCursorPos(float x, float y);
    private static native void nativeSendMouseButton(int button, int action, int mods);
    private static native void nativeSendScroll(double xoffset, double yoffset);
    private static native void nativeSendScreenSize(int width, int height);

    // Method native yang dicari lewat nama simbol Java_org_lwjgl_glfw_CallbackBridge_*.
    public static native boolean nativeSetInputReady(boolean ready);
    public static native void nativeSetGrabbing(boolean grabbing);
    public static native String nativeClipboard(int action, byte[] copy);
}
