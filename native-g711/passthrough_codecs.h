#pragma once
#include "session.h"
#include "api/audio_codecs/audio_encoder.h"
#include "api/audio_codecs/audio_decoder.h"
// Definitions of the public interface's value types, not a modified WebRTC codec.
namespace webrtc {
ANAStats::ANAStats()=default;ANAStats::ANAStats(const ANAStats&)=default;ANAStats::~ANAStats()=default;
AudioEncoder::EncodedInfo::EncodedInfo()=default;
AudioEncoder::EncodedInfo::EncodedInfo(const EncodedInfo&)=default;
AudioEncoder::EncodedInfo::EncodedInfo(EncodedInfo&&)=default;
AudioEncoder::EncodedInfo::~EncodedInfo()=default;
AudioEncoder::EncodedInfo& AudioEncoder::EncodedInfo::operator=(const EncodedInfo&)=default;
AudioEncoder::EncodedInfo& AudioEncoder::EncodedInfo::operator=(EncodedInfo&&)=default;
AudioDecoder::ParseResult::ParseResult()=default;
AudioDecoder::ParseResult::ParseResult(uint32_t t,int p,std::unique_ptr<EncodedAudioFrame> f):timestamp(t),priority(p),frame(std::move(f)){}
AudioDecoder::ParseResult::ParseResult(ParseResult&&)=default;
AudioDecoder::ParseResult::~ParseResult()=default;
AudioDecoder::ParseResult& AudioDecoder::ParseResult::operator=(ParseResult&&)=default;
}
class PassthroughEncoder final: public webrtc::AudioEncoder {
 Session* session;int payload;bool half=false;
 public:
 PassthroughEncoder(Session* s,int p):session(s),payload(p){session->retain();session->encoders++;}
 ~PassthroughEncoder()override{session->release();}
 int SampleRateHz()const override{return 8000;}
 size_t NumChannels()const override{return 1;}
 int RtpTimestampRateHz()const override{return 8000;}
 size_t Num10MsFramesInNextPacket()const override{return 2;}
 size_t Max10MsFramesInAPacket()const override{return 2;}
 int GetTargetBitrate()const override{return 64000;}
 void Reset()override{half=false;}
 bool SetFec(bool b)override{return !b;}
 bool SetDtx(bool b)override{return !b;}
 bool GetDtx()const override{return false;}
 bool SetApplication(Application)override{return true;}
 void SetMaxPlaybackRate(int)override{}
 void SetTargetBitrate(int)override{}
 rtc::ArrayView<std::unique_ptr<webrtc::AudioEncoder>> ReclaimContainedEncoders()override{return {};}
 bool EnableAudioNetworkAdaptor(const std::string&,webrtc::RtcEventLog*)override{return false;}
 void DisableAudioNetworkAdaptor()override{}
 void OnReceivedUplinkPacketLossFraction(float)override{}
 void OnReceivedUplinkRecoverablePacketLossFraction(float)override{}
 void OnReceivedTargetAudioBitrate(int)override{}
 void OnReceivedUplinkBandwidth(int,absl::optional<int64_t>)override{}
 void OnReceivedUplinkAllocation(webrtc::BitrateAllocationUpdate)override{}
 void OnReceivedRtt(int)override{}
 void OnReceivedOverhead(size_t)override{}
 void SetReceiverFrameLengthRange(int,int)override{}
 webrtc::ANAStats GetANAStats()const override{return {};}
 absl::optional<std::pair<webrtc::TimeDelta,webrtc::TimeDelta>> GetFrameLengthRange()const override{return std::make_pair(webrtc::TimeDelta::Millis(20),webrtc::TimeDelta::Millis(20));}
 absl::optional<std::pair<webrtc::DataRate,webrtc::DataRate>> GetBitrateRange()const override{return std::make_pair(webrtc::DataRate::BitsPerSec(64000),webrtc::DataRate::BitsPerSec(64000));}
 protected:
 EncodedInfo EncodeImpl(uint32_t timestamp,rtc::ArrayView<const int16_t>,rtc::Buffer* encoded)override {
  EncodedInfo info;
  half=!half;if(half)return info;
  std::lock_guard<std::mutex> lock(session->mutex);
  if(session->closed || (!session->muted && session->tx.empty()))return info;
  std::vector<uint8_t> frame;
  if(session->muted)frame.assign(160,session->law==8?0xd5:0xff);
  else {frame=std::move(session->tx.front());session->tx.pop_front();}
  encoded->AppendData(frame.data(),frame.size());
  info.encoded_bytes=frame.size();info.encoded_timestamp=timestamp-80;info.payload_type=payload;
  info.encoder_type=session->law==8?CodecType::kPcmA:CodecType::kPcmU;
  session->encoded++;return info;
 }
};
class PassthroughDecoder final: public webrtc::AudioDecoder {
 Session* session;
 public:
 explicit PassthroughDecoder(Session* s):session(s){session->retain();session->decoders++;}
 ~PassthroughDecoder()override{session->release();}
 std::vector<ParseResult> ParsePayload(rtc::Buffer&& payload,uint32_t)override {
  std::lock_guard<std::mutex> lock(session->mutex);
  if(!session->closed){session->rx.emplace_back(payload.data(),payload.data()+payload.size());session->received++;while(session->rx.size()>100)session->rx.pop_front();}
  // Deliver encoded bytes at packet arrival; do not ask NetEq to decode them.
  return {};
 }
 bool HasDecodePlc()const override{return false;}
 size_t DecodePlc(size_t,int16_t*)override{return 0;}
 void GeneratePlc(size_t,rtc::BufferT<int16_t>*)override{}
 void Reset()override{}
 int ErrorCode()override{return 0;}
 int PacketDuration(const uint8_t*,size_t n)const override{return static_cast<int>(n);}
 int PacketDurationRedundant(const uint8_t*,size_t)const override{return -1;}
 bool PacketHasFec(const uint8_t*,size_t)const override{return false;}
 int SampleRateHz()const override{return 8000;}
 size_t Channels()const override{return 1;}
 protected:
 int DecodeInternal(const uint8_t*,size_t,int,int16_t*,SpeechType*)override{session->decoded++;return -1;}
 int DecodeRedundantInternal(const uint8_t*,size_t,int,int16_t*,SpeechType*)override{session->decoded++;return -1;}
};
