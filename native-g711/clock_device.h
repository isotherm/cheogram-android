#pragma once
#include <atomic>
#include <thread>
#include <mutex>
#include <chrono>
#include <cstring>
#include "api/audio/audio_device.h"
#include "session.h"
using webrtc::AudioTransport;
using webrtc::kAdmMaxDeviceNameSize;
using webrtc::kAdmMaxGuidSize;
class ClockDevice final: public webrtc::AudioDeviceModule {
    mutable std::atomic<int> refs{1};
    std::atomic<bool> initialized{false},playing{false},recording{false};
    std::mutex callback_mutex;
    webrtc::AudioTransport* transport=nullptr;
    std::thread worker;
    Session* session;
    void drive(){
        auto next=std::chrono::steady_clock::now();
        int16_t zeros[80]={},discard[80]={};
        while(initialized){
            {std::lock_guard<std::mutex> lock(callback_mutex);
             if(transport && recording && !session->closed){uint32_t level=0;transport->RecordedDataIsAvailable(zeros,80,2,1,8000,0,0,0,false,level);session->ticks++;}
             if(transport && playing && !session->closed){size_t samples=0;int64_t elapsed=0,ntp=0;transport->NeedMorePlayData(80,2,1,8000,discard,samples,&elapsed,&ntp);}}
            next+=std::chrono::milliseconds(10);std::this_thread::sleep_until(next);
        }
    }
 public:
    explicit ClockDevice(Session* s):session(s){session->retain();}
    ~ClockDevice()override{Terminate();session->release();}
    void AddRef()const override{++refs;}
    webrtc::RefCountReleaseStatus Release()const override{if(--refs==0){delete this;return webrtc::RefCountReleaseStatus::kDroppedLastRef;}return webrtc::RefCountReleaseStatus::kOtherRefsRemained;}
    int32_t ActiveAudioLayer(AudioLayer* audioLayer) const override {*audioLayer=kDummyAudio;return 0;}
    int32_t RegisterAudioCallback(AudioTransport* audioCallback) override {std::lock_guard<std::mutex> lock(callback_mutex);transport=audioCallback;return 0;}
    int32_t Init() override {if(!initialized.exchange(true))worker=std::thread([this]{drive();});return 0;}
    int32_t Terminate() override {initialized=false;if(worker.joinable())worker.join();return 0;}
    bool Initialized() const override {return initialized;}
    int16_t PlayoutDevices() override {return 1;}
    int16_t RecordingDevices() override {return 1;}
    int32_t PlayoutDeviceName(uint16_t index, char name[kAdmMaxDeviceNameSize], char guid[kAdmMaxGuidSize]) override {strcpy(name,"Network PCM clock");guid[0]=0;return 0;}
    int32_t RecordingDeviceName(uint16_t index, char name[kAdmMaxDeviceNameSize], char guid[kAdmMaxGuidSize]) override {strcpy(name,"Network PCM clock");guid[0]=0;return 0;}
    int32_t SetPlayoutDevice(uint16_t index) override {return 0;}
    int32_t SetPlayoutDevice(WindowsDeviceType device) override {return 0;}
    int32_t SetRecordingDevice(uint16_t index) override {return 0;}
    int32_t SetRecordingDevice(WindowsDeviceType device) override {return 0;}
    int32_t PlayoutIsAvailable(bool* available) override {*available=true;return 0;}
    int32_t InitPlayout() override {return 0;}
    bool PlayoutIsInitialized() const override {return true;}
    int32_t RecordingIsAvailable(bool* available) override {*available=true;return 0;}
    int32_t InitRecording() override {return 0;}
    bool RecordingIsInitialized() const override {return true;}
    int32_t StartPlayout() override {playing=true;return 0;}
    int32_t StopPlayout() override {playing=false;return 0;}
    bool Playing() const override {return playing;}
    int32_t StartRecording() override {recording=true;return 0;}
    int32_t StopRecording() override {recording=false;return 0;}
    bool Recording() const override {return recording;}
    int32_t InitSpeaker() override {return 0;}
    bool SpeakerIsInitialized() const override {return true;}
    int32_t InitMicrophone() override {return 0;}
    bool MicrophoneIsInitialized() const override {return true;}
    int32_t SpeakerVolumeIsAvailable(bool* available) override {*available=false;return 0;}
    int32_t SetSpeakerVolume(uint32_t volume) override {return 0;}
    int32_t SpeakerVolume(uint32_t* volume) const override {*volume=0;return 0;}
    int32_t MaxSpeakerVolume(uint32_t* maxVolume) const override {*maxVolume=0;return 0;}
    int32_t MinSpeakerVolume(uint32_t* minVolume) const override {*minVolume=0;return 0;}
    int32_t MicrophoneVolumeIsAvailable(bool* available) override {*available=false;return 0;}
    int32_t SetMicrophoneVolume(uint32_t volume) override {return 0;}
    int32_t MicrophoneVolume(uint32_t* volume) const override {*volume=0;return 0;}
    int32_t MaxMicrophoneVolume(uint32_t* maxVolume) const override {*maxVolume=0;return 0;}
    int32_t MinMicrophoneVolume(uint32_t* minVolume) const override {*minVolume=0;return 0;}
    int32_t SpeakerMuteIsAvailable(bool* available) override {*available=false;return 0;}
    int32_t SetSpeakerMute(bool enable) override {return 0;}
    int32_t SpeakerMute(bool* enabled) const override {*enabled=false;return 0;}
    int32_t MicrophoneMuteIsAvailable(bool* available) override {*available=false;return 0;}
    int32_t SetMicrophoneMute(bool enable) override {return 0;}
    int32_t MicrophoneMute(bool* enabled) const override {*enabled=false;return 0;}
    int32_t StereoPlayoutIsAvailable(bool* available) const override {*available=false;return 0;}
    int32_t SetStereoPlayout(bool enable) override {return 0;}
    int32_t StereoPlayout(bool* enabled) const override {*enabled=false;return 0;}
    int32_t StereoRecordingIsAvailable(bool* available) const override {*available=false;return 0;}
    int32_t SetStereoRecording(bool enable) override {return 0;}
    int32_t StereoRecording(bool* enabled) const override {*enabled=false;return 0;}
    int32_t PlayoutDelay(uint16_t* delayMS) const override {*delayMS=0;return 0;}
    bool BuiltInAECIsAvailable() const override {return false;}
    bool BuiltInAGCIsAvailable() const override {return false;}
    bool BuiltInNSIsAvailable() const override {return false;}
    int32_t EnableBuiltInAEC(bool enable) override {return 0;}
    int32_t EnableBuiltInAGC(bool enable) override {return 0;}
    int32_t EnableBuiltInNS(bool enable) override {return 0;}
};
