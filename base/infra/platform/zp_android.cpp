/* Android: the program's folders, its other processes, the system's choosers and the window's surface.
 *
 * The Java side is android/app/src/main/java/org/projectzohar/android. A game session runs in an activity of
 * its own with a process of its own, as it does on the other systems. The starting process gives it a status
 * file: the session holds a lock on it while it runs, which the system lets go of however the process ends,
 * and writes its exit status into it at the end. */
#include "zp_android.h"

#include "zohar/zlog.h"
#include "zohar/zp.h"

#include <SDL3/SDL.h>

#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <jni.h>
#include <mutex>
#include <string>
#include <sys/file.h>
#include <unistd.h>
#include <vector>

namespace {

int log_channel() {
    static const int channel = zlog_channel("platform");
    return channel;
}

std::string folder_of(const char *variable) {
    const char *value = std::getenv(variable);
    std::string folder = value && value[0] ? value : ".";
    if (folder.back() != '/')
        folder += '/';
    return folder;
}

/* The activity and one of its methods, for one call. */
struct ActivityCall {
    JNIEnv *env = nullptr;
    jobject activity = nullptr;
    jmethodID method = nullptr;

    ActivityCall(const char *name, const char *signature) {
        env = static_cast<JNIEnv *>(SDL_GetAndroidJNIEnv());
        activity = env ? static_cast<jobject>(SDL_GetAndroidActivity()) : nullptr;
        if (!activity)
            return;
        jclass type = env->GetObjectClass(activity);
        method = env->GetMethodID(type, name, signature);
        env->DeleteLocalRef(type);
        if (failed())
            method = nullptr;
    }
    ActivityCall(const ActivityCall &) = delete;
    ActivityCall &operator=(const ActivityCall &) = delete;
    ~ActivityCall() {
        if (activity)
            env->DeleteLocalRef(activity);
    }
    /* Whether the last call threw. The exception is written to the log and cleared. */
    bool failed() {
        if (!env->ExceptionCheck())
            return false;
        env->ExceptionDescribe();
        env->ExceptionClear();
        return true;
    }
};

/* ---- The window's surface ---- */

std::recursive_mutex g_surface_mutex;
SDL_Window *g_window = nullptr;
bool g_surface_gone = false;

/* ---- Processes ---- */

struct AndroidProcess {
    std::string status_file;
    uint64_t started_ns = 0;
};

/* How long a new activity may take until it holds its status file. */
const uint64_t kStartLimitNs = 60000000000ull;

int g_status_fd = -1; /* of this process, when another one started it */

std::string read_status(int fd) {
    char text[64] = "";
    const ssize_t n = pread(fd, text, sizeof(text) - 1, 0);
    return n > 0 ? std::string(text, static_cast<size_t>(n)) : std::string();
}

/* ---- Choosers ---- */

struct Pick {
    void (*chosen)(void *, const char *);
    void *user;
};

} // namespace

std::string zp_android_program_folder() {
    return folder_of("ZOHAR_PROGRAM_DIR");
}

std::string zp_android_data_folder() {
    return folder_of("ZOHAR_DATA_DIR");
}

void zp_android_started() {
    ActivityCall call("onProgramStarted", "()V");
    if (call.method) {
        call.env->CallVoidMethod(call.activity, call.method);
        call.failed();
    }
}

void zp_android_set_window(SDL_Window *window) {
    std::lock_guard<std::recursive_mutex> lock(g_surface_mutex);
    g_window = window;
}

void *zp_android_surface_lock(void) {
    g_surface_mutex.lock();
    if (g_surface_gone || !g_window)
        return nullptr;
    return SDL_GetPointerProperty(SDL_GetWindowProperties(g_window), SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER, nullptr);
}

void zp_android_surface_unlock(void) {
    g_surface_mutex.unlock();
}

/* From the thread of the interface: before the surface goes, and after another one came. */
extern "C" JNIEXPORT void JNICALL Java_org_projectzohar_android_ZoharActivity_nativeSurfaceGone(JNIEnv *, jclass,
                                                                                               jboolean gone) {
    std::lock_guard<std::recursive_mutex> lock(g_surface_mutex);
    g_surface_gone = gone;
}

void zp_android_process_begin(void) {
    const char *path = std::getenv("ZOHAR_STATUS_FILE");
    if (!path || !path[0])
        return;
    g_status_fd = open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (g_status_fd < 0)
        return;
    flock(g_status_fd, LOCK_EX);
    static const char kRuns[] = "run";
    (void)!pwrite(g_status_fd, kRuns, sizeof(kRuns) - 1, 0);
}

void zp_android_process_end(int status) {
    if (g_status_fd < 0)
        return;
    char text[32];
    const int n = std::snprintf(text, sizeof(text), "end %d\n", status);
    (void)!pwrite(g_status_fd, text, static_cast<size_t>(n), 0);
    /* The lock stays until the process ends, which is what the starter waits for. */
}

ZpProcess *zp_spawn_self_start(const char *const *argv) {
    std::vector<const char *> args;
    bool session = false;
    for (int i = 0; argv && argv[i]; i++) {
        /* A run without a window, as the launcher's artwork makes: an activity always has one. */
        if (!std::strcmp(argv[i], "--hidden")) {
            zlog_write(log_channel(), ZLOG_INFO, "a hidden run cannot be started on Android");
            return nullptr;
        }
        session |= !std::strcmp(argv[i], "--game") || !std::strcmp(argv[i], "--flash");
        args.push_back(argv[i]);
    }

    AndroidProcess *process = new AndroidProcess();
    process->started_ns = SDL_GetTicksNS();
    char folder[1024] = "";
    zp_path(ZP_PATH_CACHE, folder, sizeof(folder));
    char name[64];
    std::snprintf(name, sizeof(name), "session-%d-%llu.status", static_cast<int>(getpid()),
                  static_cast<unsigned long long>(process->started_ns));
    process->status_file = std::string(folder) + name;

    bool started = false;
    ActivityCall call("startProgram", "([Ljava/lang/String;Ljava/lang/String;Z)Z");
    if (call.method) {
        JNIEnv *env = call.env;
        jclass string_type = env->FindClass("java/lang/String");
        jobjectArray list = env->NewObjectArray(static_cast<jsize>(args.size()), string_type, nullptr);
        for (size_t i = 0; i < args.size(); i++) {
            jstring text = env->NewStringUTF(args[i]);
            env->SetObjectArrayElement(list, static_cast<jsize>(i), text);
            env->DeleteLocalRef(text);
        }
        jstring status = env->NewStringUTF(process->status_file.c_str());
        started = env->CallBooleanMethod(call.activity, call.method, list, status, static_cast<jboolean>(session));
        started = !call.failed() && started;
        env->DeleteLocalRef(status);
        env->DeleteLocalRef(list);
        env->DeleteLocalRef(string_type);
    }
    if (!started) {
        zlog_write(log_channel(), ZLOG_ERROR, "the activity of the session could not be started");
        delete process;
        return nullptr;
    }
    return reinterpret_cast<ZpProcess *>(process);
}

bool zp_process_finished(ZpProcess *handle, int *exit_code) {
    AndroidProcess *process = reinterpret_cast<AndroidProcess *>(handle);
    int code = -1;
    bool finished = false;
    const int fd = open(process->status_file.c_str(), O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        finished = SDL_GetTicksNS() - process->started_ns > kStartLimitNs;
    } else {
        /* Over once its process is gone, not when it wrote its status: another session started until then
         * would get the same process. */
        if (read_status(fd).empty()) {
            finished = SDL_GetTicksNS() - process->started_ns > kStartLimitNs;
        } else if (flock(fd, LOCK_SH | LOCK_NB) == 0) {
            finished = true;
            if (std::sscanf(read_status(fd).c_str(), "end %d", &code) != 1)
                code = -1;
        }
        close(fd);
    }
    if (finished && exit_code)
        *exit_code = code;
    return finished;
}

void zp_process_kill(ZpProcess *) {
    /* Only runs without a window are ended this way, and none can be started. */
}

void zp_process_lower(ZpProcess *) {}

void zp_process_free(ZpProcess *handle) {
    AndroidProcess *process = reinterpret_cast<AndroidProcess *>(handle);
    if (process)
        unlink(process->status_file.c_str());
    delete process;
}

int zp_spawn_self(const char *const *argv, int *exit_code) {
    ZpProcess *process = zp_spawn_self_start(argv);
    if (!process)
        return Z_ERROR_IO;
    int code = -1;
    while (!zp_process_finished(process, &code)) {
        SDL_PumpEvents();
        SDL_Delay(50);
    }
    zp_process_free(process);
    if (exit_code)
        *exit_code = code;
    return Z_OK;
}

void zp_android_pick(int kind, const char *default_name, void (*chosen)(void *user, const char *path), void *user) {
    Pick *pick = new Pick{chosen, user};
    ActivityCall call("pick", "(ILjava/lang/String;J)V");
    if (call.method) {
        jstring name = call.env->NewStringUTF(default_name ? default_name : "");
        call.env->CallVoidMethod(call.activity, call.method, static_cast<jint>(kind), name,
                                 static_cast<jlong>(reinterpret_cast<intptr_t>(pick)));
        const bool failed = call.failed();
        call.env->DeleteLocalRef(name);
        if (!failed)
            return;
    }
    chosen(user, nullptr);
    delete pick;
}

/* The answer to pick: the path, or null when nothing was chosen. */
extern "C" JNIEXPORT void JNICALL Java_org_projectzohar_android_ZoharActivity_nativePicked(JNIEnv *env, jclass,
                                                                                          jlong token, jstring path) {
    Pick *pick = reinterpret_cast<Pick *>(static_cast<intptr_t>(token));
    if (!pick)
        return;
    const char *text = path ? env->GetStringUTFChars(path, nullptr) : nullptr;
    pick->chosen(pick->user, text);
    if (text)
        env->ReleaseStringUTFChars(path, text);
    delete pick;
}
