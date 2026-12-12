import pathlib,re
root=pathlib.Path(__file__).resolve().parent
s=(root/'upstream/api/audio/audio_device.h').read_text();s=re.sub(r'/\*.*?\*/|//[^\n]*','',s,flags=re.S)
s=s[s.index('class AudioDeviceModule :'):s.index('class AudioDeviceModuleForTest :')]
methods=re.findall(r'virtual\s+([^;{}]+?)\s*=\s*0\s*;',s,re.S)
body={
'ActiveAudioLayer':'*audioLayer=kDummyAudio;return 0;',
'RegisterAudioCallback':'std::lock_guard<std::mutex> lock(callback_mutex);transport=audioCallback;return 0;',
'Init':'if(!initialized.exchange(true))worker=std::thread([this]{drive();});return 0;',
'Terminate':'initialized=false;if(worker.joinable())worker.join();return 0;',
'Initialized':'return initialized;',
'PlayoutDevices':'return 1;','RecordingDevices':'return 1;',
'PlayoutDeviceName':'strcpy(name,"Network PCM clock");guid[0]=0;return 0;',
'RecordingDeviceName':'strcpy(name,"Network PCM clock");guid[0]=0;return 0;',
'PlayoutIsAvailable':'*available=true;return 0;', 'RecordingIsAvailable':'*available=true;return 0;',
'PlayoutIsInitialized':'return true;','RecordingIsInitialized':'return true;',
'StartPlayout':'playing=true;return 0;','StopPlayout':'playing=false;return 0;','Playing':'return playing;',
'StartRecording':'recording=true;return 0;','StopRecording':'recording=false;return 0;','Recording':'return recording;',
'SpeakerIsInitialized':'return true;','MicrophoneIsInitialized':'return true;',
'PlayoutDelay':'*delayMS=0;return 0;',
}
text='''#pragma once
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
'''
for sig in methods:
 sig=' '.join(sig.split());name=re.search(r'(\w+)\(',sig).group(1)
 if name.startswith('GetPlayoutAudio') or name.startswith('GetRecordAudio'):continue
 code=body.get(name)
 if code is None:
  ptr=re.search(r'(?:bool|uint32_t)\*\s*(\w+)',sig)
  if ptr:code='*'+ptr.group(1)+'='+('false' if 'bool*' in sig else '0')+';return 0;'
  elif sig.startswith('bool '):code='return false;'
  else:code='return 0;'
 text+='    '+sig+' override {'+code+'}\n'
text+='};\n';(root/'clock_device.h').write_text(text)
print('Generated',len(methods),'ADM methods')
