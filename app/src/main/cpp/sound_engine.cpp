// Oboe capture -> Detector (in the audio callback) -> one worker thread -> Kotlin.
#include <jni.h>
#include <cstring>
#include <oboe/Oboe.h>
#include <semaphore.h>
#include <time.h>
#include <atomic>
#include <memory>
#include <mutex>
#include <thread>
#include "detector.h"

namespace {
JavaVM *vm = nullptr;
jclass cls = nullptr;
jmethodID onSound = nullptr;

struct Event { Sound s; int64_t onsetNs; };
constexpr int SLOTS = 8;
Event ring[SLOTS];
std::atomic<uint32_t> head{0}, tail{0};
sem_t ready;

// Raw audio for the word spotter: one writer (audio callback), one reader (Kotlin thread).
constexpr uint32_t PCM = 1u << 17;
float pcm[PCM];
std::atomic<uint32_t> pcmHead{0}, pcmTail{0};
std::atomic<bool> feeding{false};
std::atomic<int> micRate{48000};
sem_t pcmReady;

int64_t nowNs() { timespec t{}; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000000000LL + t.tv_nsec; }

class Engine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback,
               public std::enable_shared_from_this<Engine> {
public:
    std::atomic<float> ratio{5.0f};
    std::shared_ptr<oboe::AudioStream> stream;
    std::atomic<bool> wanted{false};
    std::mutex lock;

    bool open() {
        std::lock_guard<std::mutex> g(lock);
        oboe::AudioStreamBuilder b;
        b.setDirection(oboe::Direction::Input)
         ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
         ->setSharingMode(oboe::SharingMode::Exclusive)
         ->setFormat(oboe::AudioFormat::Float)
         ->setFormatConversionAllowed(true)
         ->setChannelCount(oboe::ChannelCount::Mono)
         ->setChannelConversionAllowed(true)
         ->setInputPreset(oboe::InputPreset::VoiceRecognition)   // no noise suppression eating the claps
         ->setDataCallback(shared_from_this())
         ->setErrorCallback(shared_from_this());                 // native rate: no resampler in the way
        if (b.openStream(stream) != oboe::Result::OK) return false;
        det.reset(stream->getSampleRate());
        micRate = stream->getSampleRate();
        if (stream->requestStart() != oboe::Result::OK) { stream->close(); stream.reset(); return false; }
        wanted = true;
        return true;
    }
    void close() {
        std::lock_guard<std::mutex> g(lock);
        wanted = false;
        if (stream) { stream->stop(); stream->close(); stream.reset(); }
    }
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *src, void *data, int32_t frames) override {
        const float *in = static_cast<const float *>(data);
        det.setRatio(ratio.load(std::memory_order_relaxed));
        for (int i = 0; i < frames; ++i) {
            Sound s;
            if (!det.push(in[i], s)) continue;
            const uint32_t h = head.load(std::memory_order_relaxed);
            if (h - tail.load(std::memory_order_acquire) >= SLOTS) continue;
            const int64_t ago = (int64_t)(s.window + frames - 1 - i) * 1000000000LL / src->getSampleRate();
            ring[h % SLOTS] = {s, nowNs() - ago};
            head.store(h + 1, std::memory_order_release);
            sem_post(&ready);
        }
        if (feeding.load(std::memory_order_acquire)) {
            const uint32_t h = pcmHead.load(std::memory_order_relaxed);
            if (PCM - (h - pcmTail.load(std::memory_order_acquire)) >= (uint32_t)frames) {
                for (int i = 0; i < frames; ++i) pcm[(h + i) % PCM] = in[i];
                pcmHead.store(h + frames, std::memory_order_release);
                sem_post(&pcmReady);
            }
        }
        return oboe::DataCallbackResult::Continue;
    }
    // Headset plugged in or out: open again on the new device.
    void onErrorAfterClose(oboe::AudioStream *, oboe::Result r) override {
        if (r == oboe::Result::ErrorDisconnected && wanted) { { std::lock_guard<std::mutex> g(lock); stream.reset(); } open(); }
    }
private:
    Detector det;
};

std::shared_ptr<Engine> engine = std::make_shared<Engine>();

void worker() {
    JNIEnv *env = nullptr;
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
    jfloatArray arr = static_cast<jfloatArray>(env->NewGlobalRef(env->NewFloatArray(FEATS)));
    for (;;) {
        if (sem_wait(&ready) != 0) continue;
        const uint32_t t = tail.load(std::memory_order_relaxed);
        if (t == head.load(std::memory_order_acquire)) continue;
        const Event e = ring[t % SLOTS];
        tail.store(t + 1, std::memory_order_release);
        env->SetFloatArrayRegion(arr, 0, FEATS, e.s.f);
        env->CallStaticVoidMethod(cls, onSound, arr, (jfloat)e.s.level, (jlong)e.onsetNs);
        if (env->ExceptionCheck()) { env->ExceptionDescribe(); env->ExceptionClear(); }
    }
}
}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *v, void *) {
    vm = v;
    JNIEnv *env = nullptr;
    if (v->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = env->FindClass("com/tarx/app/sound/SoundNative");
    if (!local) return JNI_ERR;
    cls = static_cast<jclass>(env->NewGlobalRef(local));
    onSound = env->GetStaticMethodID(cls, "onSound", "([FFJ)V");
    if (!onSound) return JNI_ERR;
    sem_init(&ready, 0, 0);
    sem_init(&pcmReady, 0, 0);
    std::thread(worker).detach();
    return JNI_VERSION_1_6;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_tarx_app_sound_SoundNative_start(JNIEnv *, jclass, jfloat ratio) {
    engine->ratio = ratio;
    if (engine->wanted) return JNI_TRUE;
    return engine->open() ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_com_tarx_app_sound_SoundNative_stop(JNIEnv *, jclass) { engine->close(); }
extern "C" JNIEXPORT void JNICALL Java_com_tarx_app_sound_SoundNative_feed(JNIEnv *, jclass, jboolean on) {
    if (on) pcmTail.store(pcmHead.load());   // start from now, not from old audio
    feeding = on;
}
extern "C" JNIEXPORT jint JNICALL Java_com_tarx_app_sound_SoundNative_rate(JNIEnv *, jclass) { return micRate.load(); }
// Waits up to 100 ms for new audio.
extern "C" JNIEXPORT jint JNICALL Java_com_tarx_app_sound_SoundNative_read(JNIEnv *env, jclass, jfloatArray out) {
    const uint32_t t = pcmTail.load(std::memory_order_relaxed);
    if (pcmHead.load(std::memory_order_acquire) == t) {
        timespec until{};
        clock_gettime(CLOCK_REALTIME, &until);
        until.tv_nsec += 100000000L;
        if (until.tv_nsec >= 1000000000L) { until.tv_nsec -= 1000000000L; ++until.tv_sec; }
        sem_timedwait(&pcmReady, &until);
    }
    while (sem_trywait(&pcmReady) == 0) {}
    uint32_t n = pcmHead.load(std::memory_order_acquire) - t;
    n = std::min(n, (uint32_t)env->GetArrayLength(out));
    const uint32_t first = std::min(n, PCM - t % PCM);
    env->SetFloatArrayRegion(out, 0, first, pcm + t % PCM);
    if (n > first) env->SetFloatArrayRegion(out, first, n - first, pcm);
    pcmTail.store(t + n, std::memory_order_release);
    return (jint)n;
}
