// Jembatan native Axel (JNI) — peluncur JVM Minecraft Java gaya Pojav.
//
// Dua jalur peluncuran:
//
// A) JALUR POJAV (utama, mengikuti PojavLauncher v3_openjdk):
//    Memakai artefak asli Pojav yang diimpor pengguna dari APK PojavLauncher
//    resmi ke runtime/lwjgl-bridge/ (libpojavexec.so, libgl4es_114.so,
//    liblwjgl*.so, libopenal.so, libfreetype.so, libjnidispatch.so, dan
//    lwjgl-glfw-classes.jar di subfolder jars/).
//      1) Di thread Java pemanggil (nativeStartGame): dlopen libpojavexec.so
//         lalu panggil JNI_OnLoad(vm ART). Ini mendaftarkan fungsi input di
//         kelas aplikasi org.lwjgl.glfw.CallbackBridge (harus dari thread Java
//         supaya class loader aplikasi yang dipakai).
//      2) Di thread game: pasang environment, dlopen libjli/libjvm JRE17,
//         setLdLibraryPath, setupBridgeWindow(surface), chdir(gameDir), lalu
//         panggil Java_com_oracle_dalvik_VMLauncher_launchJVM dengan argv
//         ["java", opsi JVM..., "-cp", classpath, mainClass, argumen game...].
//         JLI_Launch membuat JVM di proses ini juga, persis seperti Pojav.
//      3) GLFW sisi JRE memuat libpojavexec.so (JNI_OnLoad kedua, dengan vm
//         JRE) dan menggambar lewat gl4es ke Surface Android. Input overlay
//         sentuh dikirim lewat critical_send_key / critical_send_cursor_pos /
//         critical_send_mouse_button milik libpojavexec.
//
// B) JALUR LANGSUNG (cadangan): bila libpojavexec.so tidak ada sama sekali,
//    coba JNI_CreateJavaVM + mainClass.main seperti versi sebelumnya. Ini
//    hanya berguna untuk menguji JVM; tanpa LWJGL Pojav, layar tidak tergambar.
//
// Bila ada yang kurang, status berisi "BELUM_TERSEDIA: ..." / "GAGAL: ..."
// apa adanya dan tidak pernah mengklaim game berjalan bila tidak.

#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <pthread.h>
#include <dirent.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <algorithm>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "AxelBridge"
#define LOG_TAG_JVM "AxelJvm"
#define ALOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define ALOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define JLOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG_JVM, __VA_ARGS__)

namespace axel {

static std::mutex g_mu;
static std::string g_status = "Siap.";
static bool g_running = false;

static void setStatus(const std::string &s) {
    {
        std::lock_guard<std::mutex> lk(g_mu);
        g_status = s;
    }
    ALOGI("%s", s.c_str());
}

// Akhir peluncuran (SELESAI/GAGAL): status final + izinkan percobaan berikutnya.
static void finishRun(const std::string &s) {
    {
        std::lock_guard<std::mutex> lk(g_mu);
        g_status = s;
        g_running = false;
    }
    ALOGI("%s", s.c_str());
}

static std::string getStatus() {
    std::lock_guard<std::mutex> lk(g_mu);
    return g_status;
}

static std::string envValue(const std::vector<std::string> &env, const std::string &key) {
    std::string prefix = key + "=";
    for (auto &e : env) {
        if (e.rfind(prefix, 0) == 0) return e.substr(prefix.size());
    }
    return "";
}

static bool fileExists(const std::string &path) {
    struct stat st;
    return stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

static bool dirExists(const std::string &path) {
    struct stat st;
    return stat(path.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
}

static std::vector<std::string> splitLines(const std::string &s) {
    std::vector<std::string> out;
    size_t start = 0;
    while (start <= s.size()) {
        size_t pos = s.find('\n', start);
        if (pos == std::string::npos) {
            if (start < s.size()) out.push_back(s.substr(start));
            break;
        }
        if (pos > start) out.push_back(s.substr(start, pos - start));
        start = pos + 1;
    }
    return out;
}

static std::string replaceAll(std::string s, const std::string &from, const std::string &to) {
    if (from.empty()) return s;
    size_t pos = 0;
    while ((pos = s.find(from, pos)) != std::string::npos) {
        s.replace(pos, from.size(), to);
        pos += to.size();
    }
    return s;
}

static int toInt(const std::string &s, int fallback) {
    if (s.empty()) return fallback;
    char *end = nullptr;
    long v = strtol(s.c_str(), &end, 10);
    if (end == s.c_str() || v <= 0 || v > 2147483647L) return fallback;
    return (int) v;
}

// Daftar file .so di satu folder (tidak rekursif).
static std::vector<std::string> listSoFiles(const std::string &dir) {
    std::vector<std::string> out;
    DIR *d = opendir(dir.c_str());
    if (!d) return out;
    struct dirent *ent;
    while ((ent = readdir(d)) != nullptr) {
        std::string name = ent->d_name;
        if (name.size() > 3 && name.rfind(".so", name.size() - 3) == name.size() - 3) {
            out.push_back(dir + "/" + name);
        }
    }
    closedir(d);
    return out;
}

// Daftar subfolder langsung di satu folder (mis. lib/aarch64, lib/arm, lib/amd64).
static std::vector<std::string> listSubDirs(const std::string &dir) {
    std::vector<std::string> out;
    DIR *d = opendir(dir.c_str());
    if (!d) return out;
    struct dirent *ent;
    while ((ent = readdir(d)) != nullptr) {
        std::string name = ent->d_name;
        if (name == "." || name == "..") continue;
        std::string full = dir + "/" + name;
        if (dirExists(full)) out.push_back(full);
    }
    closedir(d);
    return out;
}

// ── libpojavexec.so: sidik fungsi yang dipakai ────────────────────────────────

struct PojavLib {
    void *handle = nullptr;
    bool attempted = false;
    std::string error;      // kosong = siap; "tidak-ada" = memang tidak dipasang
    jint (*jniOnLoad)(JavaVM *, void *) = nullptr;
    jint (*launchJvm)(JNIEnv *, jclass, jobjectArray) = nullptr;
    void (*setupBridgeWindow)(JNIEnv *, jclass, jobject) = nullptr;
    void (*releaseBridgeWindow)(JNIEnv *, jclass) = nullptr;
    void (*setLdLibraryPath)(JNIEnv *, jclass, jstring) = nullptr;
    bool vmStarted = false;
};

static PojavLib g_pojav;
static std::mutex g_pojavMu;
static JavaVM *g_artVm = nullptr;

// ── Input: pointer fungsi critical_* dari libpojavexec.so ────────────────────
// Fungsi-fungsi ini dipanggil langsung dari C++ (tanpa lewat ART) dan membaca
// state pojav_environ di dalam libpojavexec.so yang sama.

struct InputLib {
    void *handle = nullptr;
    void (*setInputReady)(jboolean) = nullptr;
    jboolean (*sendChar)(jchar) = nullptr;
    jboolean (*sendCharMods)(jchar, jint) = nullptr;
    void (*sendKey)(jint, jint, jint, jint) = nullptr;
    void (*sendCursorPos)(jfloat, jfloat) = nullptr;
    void (*sendMouseButton)(jint, jint, jint) = nullptr;
    void (*sendScroll)(jdouble, jdouble) = nullptr;
    void (*sendScreenSize)(jint, jint) = nullptr;
    bool screenSizeSent = false;
    int winW = 1280;
    int winH = 720;
};

static InputLib g_input;

// Konstanta GLFW (sama dengan glfw3.h).
static const int GLFW_PRESS = 1;
static const int GLFW_RELEASE = 0;
static const int GLFW_MOUSE_BUTTON_LEFT = 0;

// ── Alihkan stdout/stderr JVM ke logcat (tag AxelJvm) + file log ─────────────

struct JvmLogPipe {
    int readFd;
    int fileFd;   // -1 bila file log tidak bisa dibuat
};

// Satu thread membaca pipa stdout/stderr JVM: diteruskan ke logcat (tag AxelJvm)
// dan ditulis ke <gameDir>/logs/axel-jvm.log.
static void *jvmLogThread(void *arg) {
    JvmLogPipe *p = (JvmLogPipe *) arg;
    char buf[2048];
    while (true) {
        ssize_t n = read(p->readFd, buf, sizeof(buf) - 1);
        if (n <= 0) break;
        if (p->fileFd >= 0) {
            ssize_t w = write(p->fileFd, buf, (size_t) n);
            (void) w;
        }
        buf[n] = '\0';
        // Buang newline di ujung supaya satu baris = satu entri logcat.
        while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r')) buf[--n] = '\0';
        if (n > 0) JLOGI("%s", buf);
    }
    if (p->fileFd >= 0) close(p->fileFd);
    close(p->readFd);
    delete p;
    return nullptr;
}

static void redirectJvmOutput(const std::string &gameDir) {
    int logFd = -1;
    if (!gameDir.empty()) {
        std::string logDir = gameDir + "/logs";
        mkdir(logDir.c_str(), 0777);
        logFd = open((logDir + "/axel-jvm.log").c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0666);
    }
    int pfd[2];
    if (pipe(pfd) != 0) {
        if (logFd >= 0) close(logFd);
        return;
    }
    dup2(pfd[1], STDOUT_FILENO);
    dup2(pfd[1], STDERR_FILENO);
    close(pfd[1]);
    JvmLogPipe *p = new JvmLogPipe{pfd[0], logFd};
    pthread_t t;
    if (pthread_create(&t, nullptr, jvmLogThread, p) == 0) {
        pthread_detach(t);
    } else {
        delete p;
        if (logFd >= 0) close(logFd);
        close(pfd[0]);
    }
    setvbuf(stdout, nullptr, _IOLBF, 0);
}

static std::string ensurePojavRegistered(JNIEnv *env, const std::string &libDir) {
    std::lock_guard<std::mutex> lk(g_pojavMu);
    if (g_pojav.attempted) {
        if (g_pojav.handle) return "";
        // Kegagalan sebelumnya tidak boleh mengunci selamanya: beri kesempatan
        // mencoba lagi setelah pengguna memperbaiki file bridge di disk.
        g_pojav.attempted = false;
    }
    g_pojav.attempted = true;

    std::string execPath = libDir + "/libpojavexec.so";
    if (!fileExists(execPath)) {
        g_pojav.error = "tidak-ada";
        return g_pojav.error;
    }
    if (env->GetJavaVM(&g_artVm) != JNI_OK || !g_artVm) {
        g_pojav.error = "JavaVM ART tidak terbaca dari thread pemanggil";
        return g_pojav.error;
    }
    void *h = dlopen(execPath.c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        const char *err = dlerror();
        g_pojav.error = std::string("dlopen libpojavexec.so gagal: ") + (err ? err : "?");
        return g_pojav.error;
    }
    auto onLoad = (jint (*)(JavaVM *, void *)) dlsym(h, "JNI_OnLoad");
    auto launch = (jint (*)(JNIEnv *, jclass, jobjectArray)) dlsym(h, "Java_com_oracle_dalvik_VMLauncher_launchJVM");
    if (!onLoad || !launch) {
        g_pojav.error = "libpojavexec.so tidak mengekspor JNI_OnLoad / launchJVM (APK Pojav tidak cocok)";
        return g_pojav.error;
    }
    // Wajib dari thread Java pemanggil: FindClass("org/lwjgl/glfw/CallbackBridge")
    // di dalam JNI_OnLoad memakai class loader aplikasi Axel.
    jint ver = onLoad(g_artVm, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        g_pojav.error = "JNI_OnLoad libpojavexec melempar exception — kelas org.lwjgl.glfw.CallbackBridge tidak cocok";
        return g_pojav.error;
    }
    if (ver < 0) {
        g_pojav.error = "JNI_OnLoad libpojavexec ditolak (kode " + std::to_string((int) ver) + ")";
        return g_pojav.error;
    }
    g_pojav.handle = h;
    g_pojav.jniOnLoad = onLoad;
    g_pojav.launchJvm = launch;
    g_pojav.setupBridgeWindow = (void (*)(JNIEnv *, jclass, jobject))
        dlsym(h, "Java_net_kdt_pojavlaunch_utils_JREUtils_setupBridgeWindow");
    g_pojav.releaseBridgeWindow = (void (*)(JNIEnv *, jclass))
        dlsym(h, "Java_net_kdt_pojavlaunch_utils_JREUtils_releaseBridgeWindow");
    g_pojav.setLdLibraryPath = (void (*)(JNIEnv *, jclass, jstring))
        dlsym(h, "Java_net_kdt_pojavlaunch_utils_JREUtils_setLdLibraryPath");

    // Pointer input (critical_* adalah fungsi global non-static di input_bridge_v3.c).
    g_input.handle = h;
    g_input.setInputReady = (void (*)(jboolean)) dlsym(h, "JavaCritical_org_lwjgl_glfw_CallbackBridge_nativeSetInputReady");
    g_input.sendChar = (jboolean (*)(jchar)) dlsym(h, "critical_send_char");
    g_input.sendCharMods = (jboolean (*)(jchar, jint)) dlsym(h, "critical_send_char_mods");
    g_input.sendKey = (void (*)(jint, jint, jint, jint)) dlsym(h, "critical_send_key");
    g_input.sendCursorPos = (void (*)(jfloat, jfloat)) dlsym(h, "critical_send_cursor_pos");
    g_input.sendMouseButton = (void (*)(jint, jint, jint)) dlsym(h, "critical_send_mouse_button");
    g_input.sendScroll = (void (*)(jdouble, jdouble)) dlsym(h, "critical_send_scroll");
    g_input.sendScreenSize = (void (*)(jint, jint)) dlsym(h, "critical_send_screen_size");
    g_input.screenSizeSent = false;
    ALOGI("libpojavexec.so siap (JNI_OnLoad ART -> %d, input=%s)",
          (int) ver, g_input.sendKey ? "ada" : "tidak ada");
    g_pojav.error.clear();
    return "";
}

// ── Input dari overlay sentuh ────────────────────────────────────────────────

static void sendInput(int eventType, float a, float b, float c) {
    (void) c;
    InputLib *in = &g_input;
    if (!in->handle) {
        ALOGI("input diabaikan (libpojavexec belum dimuat) event=%d", eventType);
        return;
    }
    if (!in->screenSizeSent && in->sendScreenSize) {
        in->sendScreenSize(in->winW, in->winH);
        in->screenSizeSent = true;
    }
    switch (eventType) {
        case 1: // KEY_DOWN
        case 2: { // KEY_UP
            int key = (int) a;
            int action = (eventType == 1) ? GLFW_PRESS : GLFW_RELEASE;
            if (in->sendKey) in->sendKey(key, 0, action, 0);
            // Tombol yang bisa diketik (mis. untuk chat) juga mengirim event char.
            if (eventType == 1 && in->sendChar && key >= 32 && key <= 126) {
                in->sendChar((jchar) key);
            }
            break;
        }
        case 3: { // TOUCH_MOVE: posisi kursor (0..1) -> piksel jendela GLFW
            if (in->sendCursorPos) {
                in->sendCursorPos(a * (float) in->winW, b * (float) in->winH);
            }
            break;
        }
        case 4: { // TOUCH_DOWN: posisi kursor + tombol kiri ditekan
            if (in->sendCursorPos) {
                in->sendCursorPos(a * (float) in->winW, b * (float) in->winH);
            }
            if (in->sendMouseButton) in->sendMouseButton(GLFW_MOUSE_BUTTON_LEFT, GLFW_PRESS, 0);
            break;
        }
        case 5: // TOUCH_UP: tombol kiri dilepas
            if (in->sendMouseButton) in->sendMouseButton(GLFW_MOUSE_BUTTON_LEFT, GLFW_RELEASE, 0);
            break;
        case 6: // SCROLL: a = xoffset, b = yoffset
            if (in->sendScroll) in->sendScroll((jdouble) a, (jdouble) b);
            break;
        default:
            break;
    }
}

// ── Pekerjaan peluncuran ─────────────────────────────────────────────────────

struct LaunchJob {
    std::string runtimeRoot;
    std::string jvmLib;
    std::string jvmHome;
    std::string libDir;
    std::string classpath;
    std::string mainClass;
    std::string gameArgs;      // dipisah '\n'
    std::string gameDir;
    std::vector<std::string> jvmArgs;
    std::vector<std::string> envVec;   // "KEY=VALUE" dari Kotlin
    jobject surface;           // GlobalRef; boleh null
};

// Semua env non-AXEL_ dari Kotlin dipasang ke proses sebelum JVM dibuat.
static void applyEnv(const std::vector<std::string> &envVec) {
    for (auto &e : envVec) {
        size_t eq = e.find('=');
        if (eq == std::string::npos || eq == 0) continue;
        std::string key = e.substr(0, eq);
        if (key.rfind("AXEL_", 0) == 0) continue;
        setenv(key.c_str(), e.substr(eq + 1).c_str(), 1);
    }
}

static std::string getEnvString(const char *key) {
    const char *v = getenv(key);
    return v ? std::string(v) : std::string();
}

// dlopen libjli + semua .so JRE (lib, lib/server, lib/jli) tanpa menggagalkan
// peluncuran bila ada yang tidak ada — libjli wajib, sisanya diuji keberadaan.
static void loadJreNativeLibs(const std::string &jvmHome, const std::string &jvmLib) {
    std::vector<std::string> candidates;
    candidates.push_back(jvmHome + "/lib/jli/libjli.so");
    candidates.push_back(jvmHome + "/lib/libjli.so");
    candidates.push_back(jvmLib);
    for (auto &p : listSoFiles(jvmHome + "/lib")) candidates.push_back(p);
    for (auto &p : listSoFiles(jvmHome + "/lib/server")) candidates.push_back(p);
    for (auto &p : listSoFiles(jvmHome + "/lib/jli")) candidates.push_back(p);
    // Pojav JRE baru (mis. JRE21): native per-arsitektur di lib/<arch>/,
    // libjli di lib/<arch>/jli, libjvm di lib/<arch>/server.
    for (auto &sub : listSubDirs(jvmHome + "/lib")) {
        for (auto &p : listSoFiles(sub)) candidates.push_back(p);
        for (auto &p : listSoFiles(sub + "/jli")) candidates.push_back(p);
        for (auto &p : listSoFiles(sub + "/server")) candidates.push_back(p);
    }
    for (auto &p : candidates) {
        if (!fileExists(p)) continue;
        void *h = dlopen(p.c_str(), RTLD_LAZY | RTLD_GLOBAL);
        if (!h) {
            const char *err = dlerror();
            ALOGI("dlopen %s -> gagal: %s", p.c_str(), err ? err : "?");
        }
    }
}

// JALUR A: peluncuran ala PojavLauncher lewat libpojavexec.so (VMLauncher).
static void runPojavLaunch(LaunchJob *job) {
    JavaVM *artVm = g_artVm;
    bool attached = false;
    // PERHATIAN jni.h NDK asimetris: GetEnv(void**) tapi AttachCurrentThread(JNIEnv**) --
    // jadi GetEnv harus lewat void* sementara, AttachCurrentThread langsung JNIEnv**.
    JNIEnv *artEnv = nullptr;
    void *envTmp = nullptr;
    if (!artVm || artVm->GetEnv(&envTmp, JNI_VERSION_1_6) != JNI_OK || !envTmp) {
        artEnv = nullptr;
        if (!artVm || artVm->AttachCurrentThread(&artEnv, nullptr) != JNI_OK || !artEnv) {
            finishRun("GAGAL: thread game tidak bisa menempel ke ART");
            return;
        }
        attached = true;
    } else {
        artEnv = (JNIEnv *) envTmp;
    }

    applyEnv(job->envVec);

    // LD_LIBRARY_PATH: <libjvm dir>:<jre>/lib/jli:<jre>/lib:... (dari Kotlin).
    std::string ldPath = getEnvString("LD_LIBRARY_PATH");
    std::string jvmDir = job->jvmHome + "/lib/server";
    {
        size_t slash = job->jvmLib.rfind('/');
        if (slash != std::string::npos) jvmDir = job->jvmLib.substr(0, slash);
        else if (!dirExists(jvmDir)) jvmDir = job->jvmHome + "/lib";
    }
    if (ldPath.empty()) {
        ldPath = job->jvmHome + "/lib/jli:" + job->jvmHome + "/lib:/system/lib64:/vendor/lib64:/vendor/lib64/hw:" + job->libDir;
    }
    std::string fullLd = jvmDir + ":" + ldPath;
    setenv("LD_LIBRARY_PATH", fullLd.c_str(), 1);
    if (g_pojav.setLdLibraryPath) {
        jstring jld = artEnv->NewStringUTF(fullLd.c_str());
        g_pojav.setLdLibraryPath(artEnv, nullptr, jld);
        artEnv->DeleteLocalRef(jld);
        if (artEnv->ExceptionCheck()) {
            artEnv->ExceptionDescribe();
            artEnv->ExceptionClear();
        }
    }

    setStatus("MEMUAT_JVM: " + job->jvmHome + " (libjli + libjvm)");
    loadJreNativeLibs(job->jvmHome, job->jvmLib);

    // Surface Android -> pojav_environ->pojavWindow (dipakai pojavInit GLFW).
    if (g_pojav.setupBridgeWindow) {
        g_pojav.setupBridgeWindow(artEnv, nullptr, job->surface);
        if (artEnv->ExceptionCheck()) {
            artEnv->ExceptionDescribe();
            artEnv->ExceptionClear();
            finishRun("GAGAL: setupBridgeWindow melempar exception");
            if (attached) artVm->DetachCurrentThread();
            return;
        }
    } else {
        finishRun("GAGAL: simbol setupBridgeWindow tidak ada di libpojavexec.so");
        if (attached) artVm->DetachCurrentThread();
        return;
    }

    if (!job->gameDir.empty()) {
        if (chdir(job->gameDir.c_str()) != 0) {
            ALOGI("chdir(%s) gagal: %s", job->gameDir.c_str(), strerror(errno));
        }
    }

    // Susun argv persis seperti Pojav: java + opsi JVM + -cp + classpath +
    // mainClass + argumen game.
    std::vector<std::string> argvS;
    argvS.push_back("java");
    for (auto &a : job->jvmArgs) argvS.push_back(a);
    argvS.push_back("-cp");
    argvS.push_back(job->classpath);
    argvS.push_back(job->mainClass);
    for (auto &g : splitLines(job->gameArgs)) argvS.push_back(g);

    ALOGI("Menjalankan JVM: mainClass=%s, %zu argumen, classpath %zu entri",
          job->mainClass.c_str(), argvS.size(), (size_t) (std::count(job->classpath.begin(), job->classpath.end(), ':') + 1));

    jclass strCls = artEnv->FindClass("java/lang/String");
    if (!strCls) {
        artEnv->ExceptionClear();
        finishRun("GAGAL: kelas java/lang/String tidak ditemukan di ART");
        if (attached) artVm->DetachCurrentThread();
        return;
    }
    jobjectArray jargs = artEnv->NewObjectArray((jsize) argvS.size(), strCls, nullptr);
    for (size_t i = 0; i < argvS.size() && jargs; ++i) {
        jstring s = artEnv->NewStringUTF(argvS[i].c_str());
        artEnv->SetObjectArrayElement(jargs, i, s);
        artEnv->DeleteLocalRef(s);
    }
    if (artEnv->ExceptionCheck() || !jargs) {
        artEnv->ExceptionDescribe();
        artEnv->ExceptionClear();
        finishRun("GAGAL: gagal menyusun argumen VMLauncher.launchJVM");
        if (attached) artVm->DetachCurrentThread();
        return;
    }

    g_pojav.vmStarted = true;
    setStatus("MENJALANKAN: " + job->mainClass + " (JVM Pojav)");
    jint rc = g_pojav.launchJvm(artEnv, nullptr, jargs);
    if (artEnv->ExceptionCheck()) {
        artEnv->ExceptionDescribe();
        artEnv->ExceptionClear();
        finishRun("GAGAL: VMLauncher.launchJVM melempar exception (lihat logcat AxelBridge/AxelJvm)");
    } else if (rc != 0) {
        finishRun("GAGAL: JVM Minecraft berhenti dengan kode " + std::to_string((int) rc) +
                  " — cek logcat tag AxelJvm untuk pesan JVM-nya");
    } else {
        finishRun("SELESAI: JVM Minecraft berhenti normal");
    }
    if (attached) artVm->DetachCurrentThread();
}

// ── JALUR B: cadangan — JNI_CreateJavaVM langsung + mainClass.main ───────────

static bool g_directVmCreated = false;

static void handSurfaceToLwjgl(JNIEnv *env, jobject surface) {
    if (!surface) return;
    struct Candidate { const char *cls; const char *method; };
    const Candidate candidates[] = {
        {"org/lwjgl/glfw/CallbackBridge", "setNativeSurface"},
        {"org/lwjgl/glfw/CallbackBridge", "setSurface"},
        {"org/lwjgl/android/AndroidSurface", "setSurface"},
    };
    for (const auto &c : candidates) {
        jclass k = env->FindClass(c.cls);
        if (!k) { if (env->ExceptionCheck()) env->ExceptionClear(); continue; }
        jmethodID m = env->GetStaticMethodID(k, c.method, "(Landroid/view/Surface;)V");
        if (m) {
            env->CallStaticVoidMethod(k, m, surface);
            if (env->ExceptionCheck()) {
                env->ExceptionDescribe();
                env->ExceptionClear();
                ALOGE("LWJGL surface handoff melempar exception");
            }
            env->DeleteLocalRef(k);
            return;
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(k);
    }
    ALOGE("Kelas handoff surface LWJGL tidak ditemukan — lanjut tanpa surface");
}

static void runDirectLaunch(LaunchJob *job) {
    setStatus("MEMUAT_JVM: " + job->jvmLib);
    void *lib = dlopen(job->jvmLib.c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (!lib) {
        const char *err = dlerror();
        finishRun(std::string("GAGAL: dlopen libjvm.so gagal: ") + (err ? err : "?"));
        return;
    }
    typedef jint (*CreateJvmT)(JavaVM **, void **, void *);
    CreateJvmT createJvm = (CreateJvmT) dlsym(lib, "JNI_CreateJavaVM");
    if (!createJvm) {
        finishRun("GAGAL: simbol JNI_CreateJavaVM tidak ada di libjvm.so");
        return;
    }

    std::vector<std::string> opts;
    opts.push_back("-Djava.class.path=" + job->classpath);
    opts.push_back("-Djava.home=" + job->jvmHome);
    bool hasLibraryPath = false;
    for (auto &a : job->jvmArgs) {
        if (a.rfind("-Djava.library.path=", 0) == 0) hasLibraryPath = true;
        opts.push_back(a);
    }
    if (!hasLibraryPath) {
        opts.push_back("-Djava.library.path=" + job->libDir + ":" + job->jvmHome + "/lib:" + job->jvmHome + "/lib/server");
    }
    opts.push_back("-Dos.name=Linux");

    std::vector<JavaVMOption> jopts;
    jopts.reserve(opts.size());
    for (auto &o : opts) {
        JavaVMOption jo;
        jo.optionString = const_cast<char *>(o.c_str());
        jo.extraInfo = nullptr;
        jopts.push_back(jo);
    }
    JavaVMInitArgs vmArgs;
    vmArgs.version = JNI_VERSION_1_6;
    vmArgs.nOptions = (jint) jopts.size();
    vmArgs.options = jopts.data();
    vmArgs.ignoreUnrecognized = JNI_TRUE;

    setStatus("MEMBUAT_JVM: " + std::to_string(jopts.size()) + " opsi (jalur langsung)");
    JavaVM *vm = nullptr;
    JNIEnv *env = nullptr;
    jint rc = createJvm(&vm, (void **) &env, &vmArgs);
    if (rc != JNI_OK || !env) {
        finishRun("GAGAL: JNI_CreateJavaVM rc=" + std::to_string((int) rc) +
                  " (cek logcat AxelBridge: bisa jadi ABI JRE tidak cocok / namespace dlopen)");
        return;
    }
    g_directVmCreated = true;
    ALOGI("JVM dibuat (rc=0)");

    handSurfaceToLwjgl(env, job->surface);

    std::string clsName = replaceAll(job->mainClass, ".", "/");
    setStatus("MENJALANKAN: " + job->mainClass);
    jclass mainCls = env->FindClass(clsName.c_str());
    if (!mainCls) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        finishRun("GAGAL: kelas utama " + job->mainClass + " tidak ditemukan di classpath");
        return;
    }
    jmethodID mainMethod = env->GetStaticMethodID(mainCls, "main", "([Ljava/lang/String;)V");
    if (!mainMethod) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        finishRun("GAGAL: metode main(String[]) tidak ditemukan di " + job->mainClass);
        return;
    }
    std::vector<std::string> gargs = splitLines(job->gameArgs);
    jclass strCls = env->FindClass("java/lang/String");
    if (!strCls) {
        env->ExceptionClear();
        finishRun("GAGAL: kelas java/lang/String tidak ditemukan di JVM langsung");
        return;
    }
    jobjectArray jargs = env->NewObjectArray((jsize) gargs.size(), strCls, nullptr);
    if (!jargs) {
        env->ExceptionClear();
        finishRun("GAGAL: gagal menyusun argumen mainClass.main");
        return;
    }
    for (size_t i = 0; i < gargs.size(); ++i) {
        jstring s = env->NewStringUTF(gargs[i].c_str());
        env->SetObjectArrayElement(jargs, i, s);
        env->DeleteLocalRef(s);
    }
    env->CallStaticVoidMethod(mainCls, mainMethod, jargs);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        finishRun("GAGAL: mainClass melempar exception (lihat logcat AxelBridge untuk stacktrace)");
        return;
    }
    finishRun("SELESAI: mainClass kembali — game ditutup");
}

static void *gameThread(void *arg) {
    LaunchJob *job = (LaunchJob *) arg;
    if (g_pojav.launchJvm) runPojavLaunch(job);
    else runDirectLaunch(job);
    delete job;
    return nullptr;
}

// Dipanggil dari JNI nativeStartGame. Mengembalikan status awal (cepat);
// pekerjaan berat berjalan di pthread di atas.
static std::string startGame(const std::string &runtimeRoot,
                             const std::string &jvmHome,
                             const std::string &libDir,
                             const std::string &classpath,
                             const std::string &mainClass,
                             const std::string &gameArgs,
                             const std::string &gameDir,
                             const std::vector<std::string> &jvmArgs,
                             const std::vector<std::string> &envVec,
                             jobject surfaceGlobalRef) {
    // Cari libjvm.so: JRE17 Pojav (lib/server/libjvm.so), Pojav JRE baru
    // (lib/<arch>/server/libjvm.so: aarch64/arm/amd64), atau layout lama (jvm/libjvm.so).
    std::vector<std::string> candidates = {
        jvmHome + "/lib/server/libjvm.so",
        jvmHome + "/lib/aarch64/server/libjvm.so",
        jvmHome + "/lib/arm/server/libjvm.so",
        jvmHome + "/lib/amd64/server/libjvm.so",
        jvmHome + "/lib/x86_64/server/libjvm.so",
        jvmHome + "/lib/libjvm.so",
        runtimeRoot + "/jvm/libjvm.so",
        runtimeRoot + "/jre17/lib/server/libjvm.so",
        runtimeRoot + "/jre21/lib/aarch64/server/libjvm.so",
        runtimeRoot + "/jre21/lib/arm/server/libjvm.so",
        runtimeRoot + "/jre21/lib/amd64/server/libjvm.so",
    };
    std::string jvmLib;
    for (auto &c : candidates) {
        if (fileExists(c)) { jvmLib = c; break; }
    }
    if (jvmLib.empty()) {
        return "BELUM_TERSEDIA: libjvm.so tidak ditemukan. Unduh JRE17 Pojav dulu "
               "(tombol “Unduh JRE17 Pojav” di tab Mainkan).";
    }
    if (classpath.empty()) {
        return "BELUM_TERSEDIA: classpath kosong — unduh file Minecraft dari tab Minecraft dulu.";
    }

    // Apakah libpojavexec.so ada? Dipakai untuk memilih jalur peluncuran.
    bool hasPojavExec = fileExists(libDir + "/libpojavexec.so");

    {
        std::lock_guard<std::mutex> lk(g_mu);
        if (g_running) return "SEDANG_BERJALAN: game sudah berjalan.";
        g_running = true;
    }
    if (hasPojavExec && g_pojav.handle && g_pojav.vmStarted) {
        finishRun("GAGAL: JVM Minecraft sudah pernah dijalankan di proses ini. " +
                  std::string("Tutup paksa aplikasi Axel (force stop) lalu buka lagi untuk bermain kembali."));
        return getStatus();
    }
    if (!hasPojavExec && g_directVmCreated) {
        finishRun("GAGAL: JVM sudah pernah dibuat di proses ini. Tutup paksa aplikasi Axel lalu buka lagi.");
        return getStatus();
    }

    setStatus("MENYIAPKAN: libjvm=" + jvmLib + (hasPojavExec ? " (Pojav)" : " (langsung)"));

    LaunchJob *job = new LaunchJob();
    job->runtimeRoot = runtimeRoot;
    job->jvmLib = jvmLib;
    job->jvmHome = jvmHome.empty() ? runtimeRoot + "/jre17" : jvmHome;
    job->libDir = libDir;
    job->classpath = classpath;
    job->mainClass = mainClass.empty() ? "net.minecraft.client.main.Main" : mainClass;
    job->gameArgs = gameArgs;
    job->gameDir = gameDir;
    job->jvmArgs = jvmArgs;
    job->envVec = envVec;
    job->surface = surfaceGlobalRef;

    if (hasPojavExec) {
        // Koordinat kursor untuk input memakai ukuran jendela GLFW yang sama
        // dengan -Dglfwstub.windowWidth/Height dari Kotlin.
        g_input.winW = toInt(envValue(envVec, "AXEL_WINDOW_WIDTH"), 1280);
        g_input.winH = toInt(envValue(envVec, "AXEL_WINDOW_HEIGHT"), 720);
        if (!g_input.handle) {
            // Belum terdaftar (mis. startGame dipanggil tidak lewat nativeStartGame).
            finishRun("GAGAL: bridge input Pojav belum terdaftar");
            delete job;
            return getStatus();
        }
        redirectJvmOutput(gameDir);
    }

    pthread_t th;
    if (pthread_create(&th, nullptr, gameThread, job) != 0) {
        finishRun("GAGAL: pthread_create gagal");
        delete job;
        return getStatus();
    }
    pthread_detach(th);
    return "MEMULAI: JVM Minecraft disiapkan di thread game";
}

} // namespace axel

// ── JNI ────────────────────────────────────────────────────────────────────
extern "C" JNIEXPORT jstring JNICALL
Java_com_axel_launcher_feature_launch_nativebridge_NativeBridge_nativeStartGame(
    JNIEnv *env, jobject thiz, jobject surface, jobjectArray args, jobjectArray envArr) {
    (void) thiz;
    auto toVec = [&](jobjectArray arr) {
        std::vector<std::string> out;
        if (!arr) return out;
        jsize n = env->GetArrayLength(arr);
        for (jsize i = 0; i < n; ++i) {
            auto item = (jstring) env->GetObjectArrayElement(arr, i);
            if (item) {
                const char *s = env->GetStringUTFChars(item, nullptr);
                out.emplace_back(s ? s : "");
                if (s) env->ReleaseStringUTFChars(item, s);
                env->DeleteLocalRef(item);
            }
        }
        return out;
    };
    std::vector<std::string> jvmArgs = toVec(args);
    std::vector<std::string> envVec = toVec(envArr);

    std::string runtimeRoot = axel::envValue(envVec, "AXEL_RUNTIME_ROOT");
    if (runtimeRoot.empty()) runtimeRoot = "/data/data/com.axel.launcher/files/runtime";
    std::string jvmHome = axel::envValue(envVec, "AXEL_JVM_HOME");
    std::string libDir = axel::envValue(envVec, "AXEL_LIB_DIR");
    if (libDir.empty()) libDir = runtimeRoot + "/lwjgl-bridge";
    std::string classpath = axel::envValue(envVec, "AXEL_CLASSPATH");
    std::string mainClass = axel::envValue(envVec, "AXEL_MAIN_CLASS");
    std::string gameArgs = axel::envValue(envVec, "AXEL_GAME_ARGS");
    std::string gameDir = axel::envValue(envVec, "AXEL_GAME_DIR");

    // Daftarkan bridge input Pojav di ART dari thread Java ini (class loader
    // aplikasi). Bila libpojavexec.so tidak ada, jalur langsung yang dipakai.
    std::string regErr = axel::ensurePojavRegistered(env, libDir);
    if (!regErr.empty() && regErr != "tidak-ada") {
        std::string msg = "GAGAL: bridge Pojav tidak bisa dimuat: " + regErr;
        // Kembalikan langsung tanpa memulai thread game.
        return env->NewStringUTF(msg.c_str());
    }

    jobject surfaceRef = surface ? env->NewGlobalRef(surface) : nullptr;
    std::string status = axel::startGame(
        runtimeRoot, jvmHome, libDir, classpath, mainClass, gameArgs, gameDir, jvmArgs, envVec, surfaceRef);
    return env->NewStringUTF(status.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_axel_launcher_feature_launch_nativebridge_NativeBridge_nativeStatus(
    JNIEnv *env, jobject /*thiz*/) {
    return env->NewStringUTF(axel::getStatus().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_axel_launcher_feature_launch_nativebridge_NativeBridge_nativeSendInput(
    JNIEnv * /*env*/, jobject /*thiz*/, jint eventType, jfloat a, jfloat b, jfloat c) {
    axel::sendInput((int) eventType, (float) a, (float) b, (float) c);
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * /*vm*/, void * /*reserved*/) {
    ALOGI("libaxelbridge dimuat (JNI_OnLoad).");
    return JNI_VERSION_1_6;
}
