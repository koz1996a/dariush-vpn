#include <jni.h>
#include <string>
#include <exception>

#include <client/ovpncli.hpp>

namespace {

class DariushOpenVPNClient final : public openvpn::ClientAPI::OpenVPNClient {
public:
    bool pause_on_connection_timeout() override { return true; }

    void event(const openvpn::ClientAPI::Event &) override {}
    void acc_event(const openvpn::ClientAPI::AppCustomControlMessageEvent &) override {}
    void log(const openvpn::ClientAPI::LogInfo &) override {}

    void external_pki_cert_request(openvpn::ClientAPI::ExternalPKICertRequest &request) override {
        request.error = true;
        request.errorText = "External PKI is not implemented by Dariush yet";
    }

    void external_pki_sign_request(openvpn::ClientAPI::ExternalPKISignRequest &request) override {
        request.error = true;
        request.errorText = "External PKI is not implemented by Dariush yet";
    }
};

std::string from_java(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring to_java(JNIEnv *env, const std::string &value) {
    return env->NewStringUTF(value.c_str());
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeCoreVersion(JNIEnv *env, jclass) {
    try {
        return to_java(env, openvpn::ClientAPI::OpenVPNClientHelper::platform());
    } catch (const std::exception &e) {
        return to_java(env, std::string("OpenVPN Core error: ") + e.what());
    } catch (...) {
        return to_java(env, "Unknown OpenVPN Core error");
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dariush_vpn_OpenVpnNative_nativeValidateProfile(JNIEnv *env, jclass, jstring profile) {
    try {
        openvpn::ClientAPI::Config config;
        config.content = from_java(env, profile);

        DariushOpenVPNClient client;
        const openvpn::ClientAPI::EvalConfig result = client.eval_config(config);

        if (result.error) {
            return to_java(env, result.message.empty() ? "Invalid OpenVPN profile" : result.message);
        }

        return to_java(env, "OK");
    } catch (const std::exception &e) {
        return to_java(env, std::string("Profile validation failed: ") + e.what());
    } catch (...) {
        return to_java(env, "Unknown profile validation error");
    }
}
