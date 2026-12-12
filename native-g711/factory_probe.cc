#include <jni.h>
#include <atomic>
#include <cstdio>
#include "clock_device.h"
#include "passthrough_codecs.h"
#include "api/audio_codecs/audio_encoder_factory.h"
#include "api/audio_codecs/audio_decoder_factory.h"

static std::atomic<int> enc_calls{0},dec_calls{0};
class EncoderFactory final: public webrtc::AudioEncoderFactory {
    webrtc::AudioEncoderFactory* base;
    Session* session;
    mutable std::atomic<int> refs{1};
 public:
    explicit EncoderFactory(webrtc::AudioEncoderFactory* p,Session* s):base(p),session(s){if(session)session->retain();}
    ~EncoderFactory() override{base->Release();if(session)session->release();}
    void AddRef()const override{++refs;}
    webrtc::RefCountReleaseStatus Release()const override{if(--refs==0){delete this;return webrtc::RefCountReleaseStatus::kDroppedLastRef;}return webrtc::RefCountReleaseStatus::kOtherRefsRemained;}
    std::vector<webrtc::AudioCodecSpec> GetSupportedEncoders()override{++enc_calls;return base->GetSupportedEncoders();}
    absl::optional<webrtc::AudioCodecInfo> QueryAudioEncoder(const webrtc::SdpAudioFormat& f)override{return base->QueryAudioEncoder(f);}
    std::unique_ptr<webrtc::AudioEncoder> Create(const webrtc::Environment& e,const webrtc::SdpAudioFormat& f,Options o)override{auto info=base->QueryAudioEncoder(f);if(session && info && info->sample_rate_hz==8000 && info->default_bitrate_bps==64000)return std::make_unique<PassthroughEncoder>(session,o.payload_type);return base->Create(e,f,o);}
};
class DecoderFactory final: public webrtc::AudioDecoderFactory {
    webrtc::AudioDecoderFactory* base;
    Session* session;
    mutable std::atomic<int> refs{1};
 public:
    explicit DecoderFactory(webrtc::AudioDecoderFactory* p,Session* s):base(p),session(s){if(session)session->retain();}
    ~DecoderFactory()override{base->Release();if(session)session->release();}
    void AddRef()const override{++refs;}
    webrtc::RefCountReleaseStatus Release()const override{if(--refs==0){delete this;return webrtc::RefCountReleaseStatus::kDroppedLastRef;}return webrtc::RefCountReleaseStatus::kOtherRefsRemained;}
    std::vector<webrtc::AudioCodecSpec> GetSupportedDecoders()override{++dec_calls;return base->GetSupportedDecoders();}
    bool IsSupportedDecoder(const webrtc::SdpAudioFormat& f)override{return base->IsSupportedDecoder(f);}
    std::unique_ptr<webrtc::AudioDecoder> MakeAudioDecoder(const webrtc::SdpAudioFormat& f,absl::optional<webrtc::AudioCodecPairId> p)override{if(session && f.clockrate_hz==8000)return std::make_unique<PassthroughDecoder>(session);return base->MakeAudioDecoder(f,p);}
    std::unique_ptr<webrtc::AudioDecoder> Create(const webrtc::Environment& e,const webrtc::SdpAudioFormat& f,absl::optional<webrtc::AudioCodecPairId> p)override{if(session && f.clockrate_hz==8000)return std::make_unique<PassthroughDecoder>(session);return base->Create(e,f,p);}
};
extern "C" JNIEXPORT jlong JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_wrapEncoder(JNIEnv*,jclass,jlong p,jlong state){return reinterpret_cast<jlong>(new EncoderFactory(reinterpret_cast<webrtc::AudioEncoderFactory*>(p),reinterpret_cast<Session*>(state)));}
extern "C" JNIEXPORT jlong JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_wrapDecoder(JNIEnv*,jclass,jlong p,jlong state){return reinterpret_cast<jlong>(new DecoderFactory(reinterpret_cast<webrtc::AudioDecoderFactory*>(p),reinterpret_cast<Session*>(state)));}
extern "C" JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_counters(JNIEnv* env,jclass){char s[160];snprintf(s,sizeof(s),"factory calls: encoder=%d decoder=%d; SdpAudioFormat=%zu AudioCodecSpec=%zu",enc_calls.load(),dec_calls.load(),sizeof(webrtc::SdpAudioFormat),sizeof(webrtc::AudioCodecSpec));return env->NewStringUTF(s);}

extern "C" JNIEXPORT jlong JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_newSession(JNIEnv*,jclass,jint law){auto s=new Session;s->law=law;return reinterpret_cast<jlong>(s);}
extern "C" JNIEXPORT jlong JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_newClock(JNIEnv*,jclass,jlong s){return reinterpret_cast<jlong>(new ClockDevice(reinterpret_cast<Session*>(s)));}
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_releaseClock(JNIEnv*,jclass,jlong p){reinterpret_cast<ClockDevice*>(p)->Release();}
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_enqueue(JNIEnv* e,jclass,jlong p,jbyteArray b){auto s=reinterpret_cast<Session*>(p);std::vector<uint8_t> bytes(e->GetArrayLength(b));e->GetByteArrayRegion(b,0,bytes.size(),reinterpret_cast<jbyte*>(bytes.data()));std::lock_guard<std::mutex> lock(s->mutex);if(s->closed || s->muted)return;s->tx.push_back(std::move(bytes));while(s->tx.size()>100)s->tx.pop_front();}
extern "C" JNIEXPORT jbyteArray JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_poll(JNIEnv* e,jclass,jlong p){auto s=reinterpret_cast<Session*>(p);std::lock_guard<std::mutex> lock(s->mutex);if(s->rx.empty())return nullptr;auto bytes=std::move(s->rx.front());s->rx.pop_front();auto result=e->NewByteArray(bytes.size());e->SetByteArrayRegion(result,0,bytes.size(),reinterpret_cast<jbyte*>(bytes.data()));return result;}
extern "C" JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_sessionStats(JNIEnv* e,jclass,jlong p){auto s=reinterpret_cast<Session*>(p);char text[200];snprintf(text,sizeof(text),"encoders=%d decoders=%d encoded=%d received=%d decodeCalls=%d clockTicks=%d",s->encoders.load(),s->decoders.load(),s->encoded.load(),s->received.load(),s->decoded.load(),s->ticks.load());return e->NewStringUTF(text);}
#include <unistd.h>
#include <fcntl.h>
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_redirectErrors(JNIEnv* e,jclass,jstring path){const char* text=e->GetStringUTFChars(path,nullptr);int fd=open(text,O_WRONLY|O_CREAT|O_TRUNC,0600);e->ReleaseStringUTFChars(path,text);if(fd>=0){dup2(fd,2);close(fd);}}

extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_setLaw(JNIEnv*,jclass,jlong p,jint law){reinterpret_cast<Session*>(p)->law=law;}
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_setMuted(JNIEnv*,jclass,jlong p,jboolean muted){auto s=reinterpret_cast<Session*>(p);std::lock_guard<std::mutex> lock(s->mutex);if(s->muted!=static_cast<bool>(muted)){s->tx.clear();s->muted=muted;}}
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_releaseSession(JNIEnv*,jclass,jlong p){auto s=reinterpret_cast<Session*>(p);s->closed=true;{std::lock_guard<std::mutex> lock(s->mutex);s->tx.clear();s->rx.clear();}s->release();}
