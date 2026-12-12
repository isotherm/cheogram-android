// Local RTP repair for host-generated ICMP port-unreachable errors.
// Speech remains encoded; all retained packets are bounded and memory-only.
#include <jni.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <sys/eventfd.h>
#include <poll.h>
#include <unistd.h>
#include <fcntl.h>
#include <time.h>
#include <sys/resource.h>
#include <linux/errqueue.h>
#include <ifaddrs.h>
#include <array>
#include <atomic>
#include <mutex>
#include <thread>
#include <cstring>
#include <cstdio>
#include <cerrno>

namespace local_rtp {
static uint64_t nowMs(){timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return uint64_t(t.tv_sec)*1000+t.tv_nsec/1000000;}
static bool localAddress(in_addr address){
    if((ntohl(address.s_addr)>>24)==127)return true;
    ifaddrs* addresses=nullptr;if(getifaddrs(&addresses))return false;
    bool found=false;for(auto p=addresses;p;p=p->ifa_next)if(p->ifa_addr&&p->ifa_addr->sa_family==AF_INET&&reinterpret_cast<sockaddr_in*>(p->ifa_addr)->sin_addr.s_addr==address.s_addr){found=true;break;}
    freeifaddrs(addresses);return found;
}
struct Frame {
    std::array<unsigned char,172> bytes{};
    uint64_t deadline=0,next=0,first=0;
    unsigned attempts=0;bool pending=false,expired=false;
};
class Repair {
    int fd=-1,wake=-1,workerNice=0;JavaVM* vm=nullptr;sockaddr_in peer{};
    std::mutex mutex;std::atomic<bool> running{false};std::thread worker;
    std::array<Frame,128> frames{};
    uint64_t originals=0,rejected=0,retried=0,expired=0,synchronous=0,sendErrors=0,maxDelay=0;
    static bool valid(const unsigned char* p,size_t n){return n==172&&p[0]==0x80&&((p[1]&127)==0||(p[1]&127)==8);}
    Frame& frame(const unsigned char* bytes,uint64_t now){
        unsigned seq=(unsigned(bytes[2])<<8)|bytes[3];Frame& f=frames[seq%frames.size()];
        if(!f.deadline||std::memcmp(f.bytes.data()+2,bytes+2,10)){
            f=Frame{};std::memcpy(f.bytes.data(),bytes,172);f.first=now;f.deadline=now+100;
        }
        return f;
    }
    void expire(Frame& f){if(!f.expired){f.expired=true;++expired;}f.pending=false;}
    void notify(){uint64_t one=1;(void)write(wake,&one,sizeof(one));}
    void errors(uint64_t now){
        for(int n=0;n<128;n++){
            unsigned char bytes[172]{},control[512];sockaddr_in destination{};
            iovec iov{bytes,sizeof(bytes)};msghdr message{};
            message.msg_name=&destination;message.msg_namelen=sizeof(destination);message.msg_iov=&iov;message.msg_iovlen=1;message.msg_control=control;message.msg_controllen=sizeof(control);
            ssize_t count=recvmsg(fd,&message,MSG_ERRQUEUE|MSG_DONTWAIT);if(count<0)break;
            if(!valid(bytes,count)||destination.sin_addr.s_addr!=peer.sin_addr.s_addr||destination.sin_port!=peer.sin_port)continue;
            bool unreachable=false;
            for(cmsghdr* c=CMSG_FIRSTHDR(&message);c;c=CMSG_NXTHDR(&message,c))if(c->cmsg_level==SOL_IP&&c->cmsg_type==IP_RECVERR&&c->cmsg_len>=CMSG_LEN(sizeof(sock_extended_err))){
                auto e=reinterpret_cast<sock_extended_err*>(CMSG_DATA(c));
                if(e->ee_origin==SO_EE_ORIGIN_ICMP&&e->ee_type==3&&e->ee_code==3)unreachable=true;
            }
            if(!unreachable)continue;
            unsigned seq=(unsigned(bytes[2])<<8)|bytes[3];Frame& f=frames[seq%frames.size()];
            // Retry only a packet submitted to this repair instance, never arbitrary quotations.
            if(!f.deadline||std::memcmp(f.bytes.data(),bytes,172))continue;
            ++rejected;
            if(now>=f.deadline||f.attempts>=128){expire(f);continue;}
            f.pending=true;f.next=now+1;
        }
    }
    void drive(){
        JNIEnv* env=nullptr;
        if(vm&&vm->AttachCurrentThread(&env,nullptr)==JNI_OK){
            jclass process=env->FindClass("android/os/Process");
            if(process){jmethodID priority=env->GetStaticMethodID(process,"setThreadPriority","(I)V");if(priority)env->CallStaticVoidMethod(process,priority,-16);}
            if(env->ExceptionCheck())env->ExceptionClear();
            vm->DetachCurrentThread();
        }
        {std::lock_guard<std::mutex> lock(mutex);workerNice=getpriority(PRIO_PROCESS,0);}
        while(running){
            int timeout=250;
            {
                std::lock_guard<std::mutex> lock(mutex);uint64_t now=nowMs();errors(now);
                for(auto& f:frames)if(f.pending){
                    if(now>=f.deadline||f.attempts>=128){expire(f);continue;}
                    if(now>=f.next){
                        ssize_t count=sendto(fd,f.bytes.data(),f.bytes.size(),0,reinterpret_cast<sockaddr*>(&peer),sizeof(peer));
                        ++f.attempts;f.next=now+1;
                        if(count==172){++retried;f.pending=false;uint64_t delay=now-f.first;if(delay>maxDelay)maxDelay=delay;}
                        else {++sendErrors;if(errno!=ECONNREFUSED&&errno!=EAGAIN&&errno!=EINTR)expire(f);}
                    }
                    if(f.pending)timeout=1;
                }
            }
            pollfd events[2]={{fd,0,0},{wake,POLLIN,0}};
            int result=poll(events,2,timeout);
            if(result>0&&(events[1].revents&POLLIN)){uint64_t value;while(read(wake,&value,sizeof(value))>0){}}
        }
    }
public:
    bool init(int original,const char* host,int port,JavaVM* machine){
        vm=machine;
        peer.sin_family=AF_INET;peer.sin_port=htons(port);
        if(port<1024||port>65535||inet_pton(AF_INET,host,&peer.sin_addr)!=1||!localAddress(peer.sin_addr))return false;
        fd=fcntl(original,F_DUPFD_CLOEXEC,0);if(fd<0)return false;
        int one=1;if(setsockopt(fd,SOL_IP,IP_RECVERR,&one,sizeof(one))){close(fd);fd=-1;return false;}
        wake=eventfd(0,EFD_NONBLOCK|EFD_CLOEXEC);if(wake<0){close(fd);fd=-1;return false;}
        running=true;worker=std::thread([this]{drive();});return true;
    }
    int send(const unsigned char* bytes,size_t count){
        if(!valid(bytes,count))return EINVAL;
        std::lock_guard<std::mutex> lock(mutex);uint64_t now=nowMs();Frame& f=frame(bytes,now);++originals;
        ssize_t result=sendto(fd,bytes,count,0,reinterpret_cast<sockaddr*>(&peer),sizeof(peer));
        if(result==ssize_t(count))return 0;
        int error=errno;
        if(error==ECONNREFUSED||error==EAGAIN||error==EINTR){++synchronous;f.pending=true;f.next=now+1;notify();return 0;}
        return error;
    }
    jstring stats(JNIEnv* env){
        std::lock_guard<std::mutex> lock(mutex);char text[256];
        snprintf(text,sizeof(text),"original=%llu rejected=%llu retried=%llu expired=%llu synchronous=%llu sendErrors=%llu maxRetryMs=%llu workerNice=%d",(unsigned long long)originals,(unsigned long long)rejected,(unsigned long long)retried,(unsigned long long)expired,(unsigned long long)synchronous,(unsigned long long)sendErrors,(unsigned long long)maxDelay,workerNice);
        return env->NewStringUTF(text);
    }
    ~Repair(){if(running.exchange(false)){notify();worker.join();}if(wake>=0)close(wake);if(fd>=0){int zero=0;setsockopt(fd,SOL_IP,IP_RECVERR,&zero,sizeof(zero));close(fd);}}
};
}
extern "C" JNIEXPORT jlong JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_newRtpRepair(JNIEnv* env,jclass,jobject descriptor,jstring host,jint port){
    jfieldID field=env->GetFieldID(env->GetObjectClass(descriptor),"descriptor","I");if(!field)return 0;
    const char* address=env->GetStringUTFChars(host,nullptr);if(!address)return 0;
    JavaVM* vm=nullptr;env->GetJavaVM(&vm);auto repair=new local_rtp::Repair;bool ok=repair->init(env->GetIntField(descriptor,field),address,port,vm);env->ReleaseStringUTFChars(host,address);
    if(!ok){delete repair;return 0;}return reinterpret_cast<jlong>(repair);
}
extern "C" JNIEXPORT jint JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_sendRtpRepair(JNIEnv* env,jclass,jlong handle,jbyteArray data,jint offset,jint length){
    if(length!=172||offset<0||offset>env->GetArrayLength(data)-length)return EINVAL;
    unsigned char bytes[172];env->GetByteArrayRegion(data,offset,length,reinterpret_cast<jbyte*>(bytes));if(env->ExceptionCheck())return EINVAL;
    return reinterpret_cast<local_rtp::Repair*>(handle)->send(bytes,length);
}
extern "C" JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_rtpRepairStats(JNIEnv* env,jclass,jlong handle){return reinterpret_cast<local_rtp::Repair*>(handle)->stats(env);}
extern "C" JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_NativeG711Hooks_releaseRtpRepair(JNIEnv*,jclass,jlong handle){delete reinterpret_cast<local_rtp::Repair*>(handle);}
