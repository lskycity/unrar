#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <string>
#include <vector>
#include <sys/stat.h>
#include <cerrno>

#include "unrar/rar.hpp"

namespace {

std::atomic_bool g_cancel_requested(false);

struct ProgressCallbackData {
    JavaVM *jvm = nullptr;
    jobject listener = nullptr;
    jmethodID onProgressMethod = nullptr;
    jlong processedBytes = 0;
    jlong totalBytes = 0;
};

std::string JStringToUtf8(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return {};
    }

    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }

    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

bool EnsureDirectoryExists(const std::string &path) {
    if (path.empty()) {
        return false;
    }

    std::string current;
    current.reserve(path.size());

    for (size_t i = 0; i < path.size(); ++i) {
        current.push_back(path[i]);
        if (path[i] == '/' && !current.empty()) {
            mkdir(current.c_str(), 0777);
        }
    }

    if (mkdir(path.c_str(), 0777) == 0 || errno == EEXIST) {
        return true;
    }

    return errno == EEXIST;
}

std::string ErrorMessageForCode(int code) {
    switch (code) {
        case ERAR_SUCCESS:
            return {};
        case ERAR_END_ARCHIVE:
            return {};
        case ERAR_NO_MEMORY:
            return "Not enough memory to extract this archive.";
        case ERAR_BAD_DATA:
            return "The archive data is damaged or the password is wrong.";
        case ERAR_BAD_ARCHIVE:
            return "This file is not a valid RAR archive.";
        case ERAR_UNKNOWN_FORMAT:
            return "Unsupported RAR archive format.";
        case ERAR_EOPEN:
            return "Failed to open the archive file.";
        case ERAR_ECREATE:
            return "Failed to create extracted files.";
        case ERAR_ECLOSE:
            return "Failed to close the archive file.";
        case ERAR_EREAD:
            return "Failed to read the archive.";
        case ERAR_EWRITE:
            return "Failed to write extracted files.";
        case ERAR_MISSING_PASSWORD:
            return "This RAR file needs a password.";
        case ERAR_BAD_PASSWORD:
            return "Wrong password.";
        case ERAR_LARGE_DICT:
            return "Archive dictionary is too large for this device.";
        default:
            return "Failed to extract RAR file.";
    }
}

int64_t ReadHeaderUnpackedSize(const RARHeaderDataEx &headerData) {
    return (static_cast<int64_t>(headerData.UnpSizeHigh) << 32) | headerData.UnpSize;
}

int64_t CalculateTotalUnpackedBytes(const std::string &archivePath, const std::string &password) {
    RAROpenArchiveDataEx openData{};
    openData.ArcName = const_cast<char *>(archivePath.c_str());
    openData.OpenMode = RAR_OM_LIST;

    HANDLE archiveHandle = RAROpenArchiveEx(&openData);
    if (archiveHandle == nullptr) {
        return 0;
    }

    if (!password.empty()) {
        RARSetPassword(archiveHandle, const_cast<char *>(password.c_str()));
    }

    int64_t totalBytes = 0;
    while (true) {
        RARHeaderDataEx headerData{};
        int readResult = RARReadHeaderEx(archiveHandle, &headerData);
        if (readResult == ERAR_END_ARCHIVE) {
            break;
        }
        if (readResult != ERAR_SUCCESS) {
            totalBytes = 0;
            break;
        }

        totalBytes += std::max<int64_t>(0, ReadHeaderUnpackedSize(headerData));
        const int processResult = RARProcessFile(archiveHandle, RAR_SKIP, nullptr, nullptr);
        if (processResult != ERAR_SUCCESS) {
            totalBytes = 0;
            break;
        }
    }

    RARCloseArchive(archiveHandle);
    return totalBytes;
}

int CALLBACK ProgressCallback(UINT msg, LPARAM userData, LPARAM /*p1*/, LPARAM p2) {
    if (g_cancel_requested.load()) {
        return -1;
    }

    if (msg != UCM_PROCESSDATA || userData == 0) {
        return 1;
    }

    auto *callbackData = reinterpret_cast<ProgressCallbackData *>(userData);
    callbackData->processedBytes += static_cast<jlong>(p2);

    if (callbackData->listener == nullptr || callbackData->onProgressMethod == nullptr) {
        return 1;
    }

    JNIEnv *env = nullptr;
    bool shouldDetach = false;
    if (callbackData->jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (callbackData->jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            return 1;
        }
        shouldDetach = true;
    }

    env->CallVoidMethod(
        callbackData->listener,
        callbackData->onProgressMethod,
        callbackData->processedBytes,
        callbackData->totalBytes
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }

    if (shouldDetach) {
        callbackData->jvm->DetachCurrentThread();
    }

    return 1;
}

}  // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_com_lskycity_unrar_RarNative_extractArchiveWithProgress(
    JNIEnv *env,
    jobject /* this */,
    jstring archivePath,
    jstring outputDirectory,
    jstring password,
    jobject progressListener
) {
    g_cancel_requested.store(false);

    const std::string archive = JStringToUtf8(env, archivePath);
    const std::string output = JStringToUtf8(env, outputDirectory);
    const std::string pwd = JStringToUtf8(env, password);

    if (archive.empty() || output.empty()) {
        return env->NewStringUTF("Archive path or output folder is empty.");
    }

    if (!EnsureDirectoryExists(output)) {
        return env->NewStringUTF("Failed to create extraction folder.");
    }

    ProgressCallbackData callbackData{};
    if (progressListener != nullptr) {
        env->GetJavaVM(&callbackData.jvm);
        callbackData.listener = env->NewGlobalRef(progressListener);
        const jclass listenerClass = env->GetObjectClass(progressListener);
        callbackData.onProgressMethod = env->GetMethodID(listenerClass, "onProgress", "(JJ)V");
        callbackData.totalBytes = static_cast<jlong>(CalculateTotalUnpackedBytes(archive, pwd));
        if (callbackData.listener != nullptr && callbackData.onProgressMethod != nullptr) {
            env->CallVoidMethod(callbackData.listener, callbackData.onProgressMethod, static_cast<jlong>(0), callbackData.totalBytes);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            }
        }
    }

    RAROpenArchiveDataEx openData{};
    openData.ArcName = const_cast<char *>(archive.c_str());
    openData.OpenMode = RAR_OM_EXTRACT;

    HANDLE archiveHandle = RAROpenArchiveEx(&openData);
    if (archiveHandle == nullptr) {
        if (callbackData.listener != nullptr) {
            env->DeleteGlobalRef(callbackData.listener);
        }
        const std::string error = ErrorMessageForCode(static_cast<int>(openData.OpenResult));
        return env->NewStringUTF(error.c_str());
    }

    if (!pwd.empty()) {
        RARSetPassword(archiveHandle, const_cast<char *>(pwd.c_str()));
    }
    if (callbackData.listener != nullptr && callbackData.onProgressMethod != nullptr) {
        RARSetCallback(archiveHandle, ProgressCallback, reinterpret_cast<LPARAM>(&callbackData));
    }

    std::vector<char> destination(output.begin(), output.end());
    if (destination.empty() || destination.back() != '/') {
        destination.push_back('/');
    }
    destination.push_back('\0');

    int processResult = ERAR_SUCCESS;
    while (true) {
        if (g_cancel_requested.load()) {
            processResult = ERAR_BAD_DATA;
            break;
        }

        RARHeaderDataEx headerData{};
        int readResult = RARReadHeaderEx(archiveHandle, &headerData);
        if (readResult == ERAR_END_ARCHIVE) {
            processResult = ERAR_SUCCESS;
            break;
        }
        if (readResult != ERAR_SUCCESS) {
            processResult = readResult;
            break;
        }

        processResult = RARProcessFile(
            archiveHandle,
            RAR_EXTRACT,
            destination.data(),
            nullptr
        );
        if (processResult != ERAR_SUCCESS) {
            break;
        }
    }

    RARCloseArchive(archiveHandle);

    if (g_cancel_requested.load()) {
        if (callbackData.listener != nullptr) {
            env->DeleteGlobalRef(callbackData.listener);
        }
        return env->NewStringUTF("Extraction canceled.");
    }

    if (callbackData.listener != nullptr) {
        env->DeleteGlobalRef(callbackData.listener);
    }

    if (processResult == ERAR_SUCCESS) {
        return nullptr;
    }

    const std::string error = ErrorMessageForCode(processResult);
    return env->NewStringUTF(error.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_lskycity_unrar_RarNative_cancelExtraction(
    JNIEnv * /* env */,
    jobject /* this */
) {
    g_cancel_requested.store(true);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_lskycity_unrar_RarNative_resetCancellation(
    JNIEnv * /* env */,
    jobject /* this */
) {
    g_cancel_requested.store(false);
}
