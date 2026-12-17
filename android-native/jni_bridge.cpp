#include <jni.h>
#include <string>
#include <exception>
#include <memory>
#include <mutex>
#include <thread>
#include <atomic>
#include <algorithm>

#include <client/ovpncli.hpp>

namespace {
JavaVM *g_vm = nullptr;
std::mutex g_mutex;
std::unique_ptr<class DariushOpenVPNClient> g_client;
std::thread g_worker;
std::atomic<bool> g_worker_done{true};
jobject g_service = nullptr;

class EnvScope {
public:
    JNIEnv *env = nullptr;
    bool attached = false;
    EnvScope() {
        if (!g_vm) return;
        if (g_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
            if (g_vm->AttachCurrentThread(&env, nullptr) == JNI_OK) attached = true;
            else env = nullptr;
        }
    }
    ~EnvScope() { if (attached) g_vm->DetachCurrentThread(); }
};

void notify_stopped() {
    EnvScope scope;
    if (!scope.env) return;
    jobject service = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (g_service) service = scope.env->NewLocalRef(g_service);
    }
    if (!service) return;
    jclass cls = scope.env->GetObjectClass(service);
    jmethodID method = scope.env->GetMethodID(cls, "onNativeStopped", "()V");
    if (method) scope.env->CallVoidMethod(service, method);
    if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
    scope.env->DeleteLocalRef(cls);
    scope.env->DeleteLocalRef(service);
}
void notify_status(const std::string &message) {
    EnvScope scope;
    if (!scope.env) return;
    jobject service = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (g_service) service = scope.env->NewLocalRef(g_service);
    }
    if (!service) return;
    jclass cls = scope.env->GetObjectClass(service);
    jmethodID method = scope.env->GetMethodID(cls, "onNativeStatus", "(Ljava/lang/String;)V");
    if (method) {
        jstring value = scope.env->NewStringUTF(message.c_str());
        scope.env->CallVoidMethod(service, method, value);
        scope.env->DeleteLocalRef(value);
    }
    if (scope.env->ExceptionCheck()) scope.env->ExceptionClear();
    scope.env->DeleteLocalRef(cls);
    scope.env->DeleteLocalRef(service);
}

bool call_bool(const char *name, const char *sig, jvalue *args) {
    EnvScope scope;
    if (!scope.env) return false;
    jobject service = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (g_service) service = scope.env->NewLocalRef(g_service);
    }
    if (!service) return false;
    jclass cls = scope.env->GetObjectClass(service);
    jmethodID method = scope.env->GetMethodID(cls, name, sig);
    jboolean result = method ? scope.env->CallBooleanMethodA(service, method, args) : JNI_FALSE;
    if (scope.env->ExceptionCheck()) { scope.env->ExceptionClear(); result = JNI_FALSE; }
    scope.env->DeleteLocalRef(cls);
    scope.env->DeleteLocalRef(service);
    return result == JNI_TRUE;
}

int call_int(const char *name) {
    EnvScope scope;
    if (!scope.env) return -1;
    jobject service = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (g_service) service = scope.env->NewLocalRef(g_service);
    }
    if (!service) return -1;
    jclass cls = scope.env->GetObjectClass(service);
    jmethodID method = scope.env->GetMethodID(cls, name, "()I");
    jint result = method ? scope.env->CallIntMethod(service, method) : -1;
    if (scope.env->ExceptionCheck()) { scope.env->ExceptionClear(); result = -1; }
    scope.env->DeleteLocalRef(cls);
    scope.env->DeleteLocalRef(service);
    return result;
}

class DariushOpenVPNClient final : public openvpn::ClientAPI::OpenVPNClient {
public:
    bool pause_on_connection_timeout() override { return true; }

    void event(const openvpn::ClientAPI::Event &ev) override {
        if (ev.name == "CONNECTED") notify_status("متصل شد");
        else if (ev.name == "DISCONNECTED") notify_status("اتصال قطع شد");
        else if (ev.error) notify_status(ev.info.empty() ? ev.name : ev.info);
    }
    void acc_event(const openvpn::ClientAPI::AppCustomControlMessageEvent &) override {}
    void log(const openvpn::ClientAPI::LogInfo &) override {}

    bool socket_protect(openvpn_io::detail::socket_type socket, std::string, bool) override {
        jvalue arg[1]; arg[0].i = static_cast<jint>(socket);
        return call_bool("protectTunnelSocket", "(I)Z", arg);
    }

    bool tun_builder_new() override {
        return call_bool("beginTunnel", "()Z", nullptr);
    }
    bool tun_builder_set_remote_address(const std::string &, bool) override { return true; }
    bool tun_builder_add_address(const std::string &address, int prefix,
                                 const std::string &, bool, bool) override {
        EnvScope scope; if (!scope.env) return false;
        jobject service = get_service(scope.env); if (!service) return false;
        jclass cls = scope.env->GetObjectClass(service);
        jmethodID method = scope.env->GetMethodID(cls, "addTunnelAddress", "(Ljava/lang/String;I)Z");
        jstring a = scope.env->NewStringUTF(address.c_str());
        jboolean ok = method ? scope.env->CallBooleanMethod(service, method, a, prefix) : JNI_FALSE;
        clear_exception(scope.env); scope.env->DeleteLocalRef(a); scope.env->DeleteLocalRef(cls); scope.env->DeleteLocalRef(service);
        return ok == JNI_TRUE;
    }
    bool tun_builder_reroute_gw(bool ipv4, bool ipv6, unsigned int) override {
        return (!ipv4 || add_route("0.0.0.0", 0)) && (!ipv6 || add_route("::", 0));
    }
    bool tun_builder_add_route(const std::string &address, int prefix, int, bool) override {
        return add_route(address, prefix);
    }
    bool tun_builder_exclude_route(const std::string &, int, int, bool) override {
        notify_status("این پروفایل شامل مسیر مستثناشده است که هنوز پشتیبانی نمی‌شود");
        return false;
    }
    bool tun_builder_set_dns_options(const openvpn::DnsOptions &dns) override {
        for (const auto &entry : dns.servers) {
            for (const auto &address : entry.second.addresses) {
                if (!add_dns(address.address)) return false;
            }
        }
        return true;
    }
    bool tun_builder_set_mtu(int mtu) override {
        EnvScope scope; if (!scope.env) return false;
        jobject service = get_service(scope.env); if (!service) return false;
        jclass cls = scope.env->GetObjectClass(service);
        jmethodID method = scope.env->GetMethodID(cls, "setTunnelMtu", "(I)Z");
        jboolean ok = method ? scope.env->CallBooleanMethod(service, method, mtu) : JNI_FALSE;
        clear_exception(scope.env); scope.env->DeleteLocalRef(cls); scope.env->DeleteLocalRef(service);
        return ok == JNI_TRUE;
    }
    int tun_builder_establish() override { return call_int("establishTunnel"); }
    void tun_builder_teardown(bool) override {
        EnvScope scope; if (!scope.env) return;
        jobject service = get_service(scope.env); if (!service) return;
        jclass cls = scope.env->GetObjectClass(service);
        jmethodID method = scope.env->GetMethodID(cls, "teardownTunnel", "()V");
        if (method) scope.env->CallVoidMethod(service, method);
        clear_exception(scope.env); scope.env->DeleteLocalRef(cls); scope.env->DeleteLocalRef(service);
    }

    void external_pki_cert_request(openvpn::ClientAPI::ExternalPKICertRequest &r) override {
        r.error = true; r.errorText = "External PKI is not implemented";
    }
    void external_pki_sign_request(openvpn::ClientAPI::ExternalPKISignRequest &r) override {
        r.error = true; r.errorText = "External PKI is not implemented";
    }

private:
    static void clear_exception(JNIEnv *env) { if (env->ExceptionCheck()) env->ExceptionClear(); }
    static jobject get_service(JNIEnv *env) {
        std::lock_guard<std::mutex> lock(g_mutex);
        return g_service ? env->NewLocalRef(g_service) : nullptr;
    }
    bool add_route(const std::string &address, int prefix) {
        EnvScope scope; if (!scope.env) return false;
        jobject service = get_service(scope.env); if (!service) return false;
        jclass cls = scope.env->GetObjectClass(service);
        jmethodID method = scope.env->GetMethodID(cls, "addTunnelRoute", "(Ljava/lang/String;I)Z");
        jstring a = scope.env->NewStringUTF(address.c_str());
        jboolean ok = method ? scope.env->CallBooleanMethod(service, method, a, prefix) : JNI_FALSE;
        clear_exception(scope.env); scope.env->DeleteLocalRef(a); scope.env->DeleteLocalRef(cls); scope.env->DeleteLocalRef(service);
        return ok == JNI_TRUE;
    }
    bool add_dns(const std::string &address) {
        EnvScope scope; if (!scope.env) return false;
        jobject service = get_service(scope.env); if (!service) return false;
        jclass cls = scope.env->GetObjectClass(service);
        jmethodID method = scope.env->GetMethodID(cls, "addTunnelDns", "(Ljava/lang/String;)Z");
        jstring a = scope.env->NewStringUTF(address.c_str());
        jboolean ok = method ? scope.env->CallBooleanMethod(service, method, a) : JNI_FALSE;
        clear_exception(scope.env); scope.env->DeleteLocalRef(a); scope.env->DeleteLocalRef(cls); scope.env->DeleteLocalRef(service);
        return ok == JNI_TRUE;
    }
};

std::string from_java(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
jstring to_java(JNIEnv *env, const std::string &value) { return env->NewStringUTF(value.c_str()); }

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeCoreVersion(JNIEnv *env, jclass) {
    try { return to_java(env, openvpn::ClientAPI::OpenVPNClientHelper::platform()); }
    catch (const std::exception &e) { return to_java(env, std::string("OpenVPN Core error: ") + e.what()); }
    catch (...) { return to_java(env, "Unknown OpenVPN Core error"); }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeValidateProfile(JNIEnv *env, jclass, jstring profile) {
    try {
        openvpn::ClientAPI::Config config; config.content = from_java(env, profile);
        DariushOpenVPNClient client;
        auto result = client.eval_config(config);
        if (result.error) return to_java(env, result.message.empty() ? "Invalid OpenVPN profile" : result.message);
        return to_java(env, "OK");
    } catch (const std::exception &e) { return to_java(env, std::string("Profile validation failed: ") + e.what()); }
    catch (...) { return to_java(env, "Unknown profile validation error"); }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeStart(JNIEnv *env, jclass, jstring profile, jobject service, jstring username, jstring password) {
    std::unique_lock<std::mutex> lock(g_mutex);
    if (g_worker.joinable()) {
        if (!g_worker_done.load()) return to_java(env, "An OpenVPN session is already running");
        lock.unlock();
        g_worker.join();
        lock.lock();
        g_client.reset();
    }
    if (!service) return to_java(env, "VPN service reference is missing");
    g_worker_done.store(false);
    g_service = env->NewGlobalRef(service);
    std::string content = from_java(env, profile);
    std::string user = from_java(env, username);
    std::string pass = from_java(env, password);
    g_client = std::make_unique<DariushOpenVPNClient>();
    DariushOpenVPNClient *client = g_client.get();
    g_worker = std::thread([client, content, user, pass]() mutable {
        try {
        notify_status("در حال بررسی پروفایل…");
        openvpn::ClientAPI::Config config;
        config.content = content;
        auto evaluated = client->eval_config(config);
        if (evaluated.error) {
            notify_status(evaluated.message.empty() ? "پروفایل نامعتبر است" : evaluated.message);
        } else {
            if (!evaluated.autologin) {
                if (user.empty() || pass.empty()) {
                    notify_status("این سرور نام کاربری و رمز عبور می‌خواهد؛ آن‌ها را در برنامه وارد کن");
                } else {
                    openvpn::ClientAPI::ProvideCreds credentials;
                    credentials.username = user;
                    credentials.password = pass;
                    std::fill(pass.begin(), pass.end(), '\0');
                    const auto credential_status = client->provide_creds(credentials);
                    std::fill(credentials.password.begin(), credentials.password.end(), '\0');
                    if (credential_status.error) {
                        notify_status(credential_status.message.empty() ? "پذیرش اطلاعات ورود ناموفق بود" : credential_status.message);
                    } else {
                        notify_status("اطلاعات ورود دریافت شد؛ در حال برقراری تونل…");
                        try {
                            auto status = client->connect();
                            if (status.error) notify_status(status.message.empty() ? "اتصال OpenVPN ناموفق بود" : status.message);
                        } catch (const std::exception &e) {
                            notify_status(std::string("خطای OpenVPN: ") + e.what());
                        } catch (...) {
                            notify_status("خطای ناشناخته در موتور OpenVPN");
                        }
                    }
                }
            } else {
                notify_status("در حال برقراری تونل OpenVPN…");
            try {
                auto status = client->connect();
                if (status.error) notify_status(status.message.empty() ? "اتصال OpenVPN ناموفق بود" : status.message);
            } catch (const std::exception &e) {
                notify_status(std::string("خطای OpenVPN: ") + e.what());
            } catch (...) {
                notify_status("خطای ناشناخته در موتور OpenVPN");
            }
            }
        }
        } catch (const std::exception &e) {
            notify_status(std::string("خطای داخلی OpenVPN: ") + e.what());
        } catch (...) {
            notify_status("خطای داخلی ناشناخته در OpenVPN");
        }
        client->stop();
        notify_stopped();
        EnvScope scope;
        if (scope.env) {
            std::lock_guard<std::mutex> guard(g_mutex);
            if (g_service) { scope.env->DeleteGlobalRef(g_service); g_service = nullptr; }
        }
        g_worker_done.store(true);
    });
    return to_java(env, "OK");
}

extern "C" JNIEXPORT void JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeStop(JNIEnv *, jclass) {
    DariushOpenVPNClient *client = nullptr;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        client = g_client.get();
    }
    if (client) client->stop();
    if (g_worker.joinable() && g_worker.get_id() != std::this_thread::get_id()) g_worker.join();
    std::lock_guard<std::mutex> lock(g_mutex);
    g_client.reset();
    g_worker_done.store(true);
}
