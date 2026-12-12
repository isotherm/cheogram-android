#include <jni.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <time.h>
#include <linux/errqueue.h>
#include <arpa/inet.h>
#include <errno.h>
#include <stdio.h>
#include <string.h>
// Test-only observation of ICMP errors. Reads at most the original RTP header,
// never logs payload bytes, and does not alter normal production sockets.
JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_KeypadRtpTrialTest_udpErrors(
    JNIEnv *env,jclass cls,jobject descriptor,jboolean enable) {
    jfieldID field=(*env)->GetFieldID(env,(*env)->GetObjectClass(env,descriptor),"descriptor","I");
    if(!field)return NULL;
    int fd=(*env)->GetIntField(env,descriptor,field);
    if(enable){int one=1;if(setsockopt(fd,SOL_IP,IP_RECVERR,&one,sizeof(one)))return (*env)->NewStringUTF(env,"enable failed");}
    char output[4096]={0};size_t used=0;
    for(int n=0;n<16;n++) {
        unsigned char header[12]={0},control[512];struct sockaddr_in destination={0};
        struct iovec iov={header,sizeof(header)};
        struct msghdr message={0};message.msg_name=&destination;message.msg_namelen=sizeof(destination);
        message.msg_iov=&iov;message.msg_iovlen=1;message.msg_control=control;message.msg_controllen=sizeof(control);
        ssize_t count=recvmsg(fd,&message,MSG_ERRQUEUE|MSG_DONTWAIT);
        if(count<0)break;
        for(struct cmsghdr *c=CMSG_FIRSTHDR(&message);c;c=CMSG_NXTHDR(&message,c))
            if(c->cmsg_level==SOL_IP&&c->cmsg_type==IP_RECVERR&&c->cmsg_len>=CMSG_LEN(sizeof(struct sock_extended_err))) {
                struct sock_extended_err *error=(struct sock_extended_err*)CMSG_DATA(c);char address[INET_ADDRSTRLEN];
                inet_ntop(AF_INET,&destination.sin_addr,address,sizeof(address));
                int written=snprintf(output+used,sizeof(output)-used,"dst=%s:%u errno=%u origin=%u type=%u code=%u seq=%u pt=%u; ",address,ntohs(destination.sin_port),error->ee_errno,error->ee_origin,error->ee_type,error->ee_code,(header[2]<<8)|header[3],header[1]&127);
                if(written<0||(size_t)written>=sizeof(output)-used)return (*env)->NewStringUTF(env,output);
                used+=written;
                struct sockaddr *offender=SO_EE_OFFENDER(error);
                if(offender->sa_family==AF_INET){char source[INET_ADDRSTRLEN];inet_ntop(AF_INET,&((struct sockaddr_in*)offender)->sin_addr,source,sizeof(source));used+=snprintf(output+used,sizeof(output)-used,"offender=%s; ",source);}

            }
    }
    return (*env)->NewStringUTF(env,output);
}
#include <net/if.h>
JNIEXPORT jint JNICALL Java_eu_siacs_conversations_sip_KeypadRtpTrialTest_sendWithInterface(
    JNIEnv *env,jclass cls,jobject descriptor,jbyteArray packet,jint offset,jint length,jstring host,jint port,jint interface) {
    jfieldID field=(*env)->GetFieldID(env,(*env)->GetObjectClass(env,descriptor),"descriptor","I");
    if(!field)return -1;int fd=(*env)->GetIntField(env,descriptor,field);
    struct sockaddr_in destination={0};destination.sin_family=AF_INET;destination.sin_port=htons(port);
    const char *text=(*env)->GetStringUTFChars(env,host,NULL);int valid=inet_pton(AF_INET,text,&destination.sin_addr);
    (*env)->ReleaseStringUTFChars(env,host,text);if(valid!=1)return EINVAL;
    jbyte *bytes=(*env)->GetByteArrayElements(env,packet,NULL);if(!bytes)return ENOMEM;
    struct iovec iov={bytes+offset,length};char control[CMSG_SPACE(sizeof(struct in_pktinfo))]={0};
    struct msghdr message={0};message.msg_name=&destination;message.msg_namelen=sizeof(destination);
    message.msg_iov=&iov;message.msg_iovlen=1;message.msg_control=control;message.msg_controllen=sizeof(control);
    struct cmsghdr *c=CMSG_FIRSTHDR(&message);c->cmsg_level=SOL_IP;c->cmsg_type=IP_PKTINFO;c->cmsg_len=CMSG_LEN(sizeof(struct in_pktinfo));
    struct in_pktinfo *info=(struct in_pktinfo*)CMSG_DATA(c);
    if(interface<0){info->ipi_ifindex=0;inet_pton(AF_INET,"127.0.0.3",&info->ipi_spec_dst);}else info->ipi_ifindex=interface;
    ssize_t sent=sendmsg(fd,&message,0);int error=sent==length?0:errno;
    (*env)->ReleaseByteArrayElements(env,packet,bytes,JNI_ABORT);return error;
}
#include <linux/netlink.h>
#include <linux/sock_diag.h>
#include <linux/inet_diag.h>
#include <sys/time.h>
#include <unistd.h>
JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_KeypadRtpTrialTest_socketInfo(JNIEnv *env,jclass cls,jstring host,jint port) {
    int fd=socket(AF_NETLINK,SOCK_DGRAM,NETLINK_SOCK_DIAG);char output[2048]={0};size_t used=0;
    if(fd<0)return (*env)->NewStringUTF(env,"diag socket denied");
    struct timeval timeout={0,200000};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout));
    struct {struct nlmsghdr header;struct inet_diag_req_v2 request;} query={0};
    query.header.nlmsg_len=sizeof(query);query.header.nlmsg_type=SOCK_DIAG_BY_FAMILY;
    query.header.nlmsg_flags=NLM_F_REQUEST;query.header.nlmsg_seq=1;
    query.request.sdiag_family=AF_INET;query.request.sdiag_protocol=IPPROTO_UDP;query.request.idiag_states=~0U;
    query.request.id.idiag_sport=htons(port);query.request.id.idiag_cookie[0]=~0U;query.request.id.idiag_cookie[1]=~0U;
    const char *address=(*env)->GetStringUTFChars(env,host,NULL);inet_pton(AF_INET,address,query.request.id.idiag_src);(*env)->ReleaseStringUTFChars(env,host,address);
    struct sockaddr_nl kernel={.nl_family=AF_NETLINK};
    int interfaces[]={0,1,7,8};
    for(int attempt=0;attempt<4;attempt++) {
    query.request.id.idiag_if=interfaces[attempt];
    used+=snprintf(output+used,sizeof(output)-used,"lookupIf=%d ",interfaces[attempt]);
    sendto(fd,&query,sizeof(query),0,(struct sockaddr*)&kernel,sizeof(kernel));
    char buffer[8192];int length=recv(fd,buffer,sizeof(buffer),0);
    for(struct nlmsghdr *h=(struct nlmsghdr*)buffer;length>0&&NLMSG_OK(h,length);h=NLMSG_NEXT(h,length)) {
        if(h->nlmsg_type==NLMSG_ERROR){struct nlmsgerr *e=NLMSG_DATA(h);used+=snprintf(output+used,sizeof(output)-used,"diagError=%d ",e->error);break;}
        if(h->nlmsg_type==NLMSG_DONE)break;
        struct inet_diag_msg *d=NLMSG_DATA(h);
        if(h->nlmsg_len<NLMSG_LENGTH(sizeof(*d)))continue;
        used+=snprintf(output+used,sizeof(output)-used,"port=%u interface=%u uid=%u inode=%u state=%u rxQueue=%u ",ntohs(d->id.idiag_sport),d->id.idiag_if,d->idiag_uid,d->idiag_inode,d->idiag_state,d->idiag_rqueue);
        if(used>sizeof(output)-256)break;
    }
    }
    close(fd);return (*env)->NewStringUTF(env,output);
}
#include <stdint.h>
#include <time.h>
struct retry_frame {unsigned char bytes[172];struct sockaddr_in peer;uint16_t sequence;uint32_t timestamp;uint64_t deadline,next;int attempts,pending;};
static struct retry_frame retry_frames[64];
static uint64_t retry_errors,retry_sent,retry_expired,retry_send_errors;
static uint64_t monotonic_ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return (uint64_t)t.tv_sec*1000+t.tv_nsec/1000000;}
JNIEXPORT void JNICALL Java_eu_siacs_conversations_sip_KeypadRtpTrialTest_retryUdpErrors(JNIEnv *env,jclass cls,jobject descriptor,jboolean reset,jstring host,jint port) {
    jfieldID field=(*env)->GetFieldID(env,(*env)->GetObjectClass(env,descriptor),"descriptor","I");if(!field)return;
    int fd=(*env)->GetIntField(env,descriptor,field);
    if(reset){memset(retry_frames,0,sizeof(retry_frames));retry_errors=retry_sent=retry_expired=retry_send_errors=0;int one=1;setsockopt(fd,SOL_IP,IP_RECVERR,&one,sizeof(one));}
    struct in_addr allowed;const char *text=(*env)->GetStringUTFChars(env,host,NULL);int valid=inet_pton(AF_INET,text,&allowed);(*env)->ReleaseStringUTFChars(env,host,text);if(valid!=1)return;
    uint64_t now=monotonic_ms();
    for(int n=0;n<64;n++) {
        unsigned char bytes[172]={0},control[512];struct sockaddr_in peer={0};struct iovec iov={bytes,sizeof(bytes)};
        struct msghdr message={0};message.msg_name=&peer;message.msg_namelen=sizeof(peer);message.msg_iov=&iov;message.msg_iovlen=1;message.msg_control=control;message.msg_controllen=sizeof(control);
        ssize_t size=recvmsg(fd,&message,MSG_ERRQUEUE|MSG_DONTWAIT);if(size<0)break;
        if(size!=172||(bytes[0]&0xc0)!=0x80||((bytes[1]&127)!=0&&(bytes[1]&127)!=8)||peer.sin_addr.s_addr!=allowed.s_addr||ntohs(peer.sin_port)!=port)continue;
        int rejected=0;for(struct cmsghdr *c=CMSG_FIRSTHDR(&message);c;c=CMSG_NXTHDR(&message,c))if(c->cmsg_level==SOL_IP&&c->cmsg_type==IP_RECVERR&&c->cmsg_len>=CMSG_LEN(sizeof(struct sock_extended_err))){struct sock_extended_err *error=(struct sock_extended_err*)CMSG_DATA(c);if(error->ee_origin==SO_EE_ORIGIN_ICMP&&error->ee_type==3&&error->ee_code==3)rejected=1;}
        if(!rejected)continue;retry_errors++;
        uint16_t sequence=(bytes[2]<<8)|bytes[3];uint32_t stamp=(uint32_t)bytes[4]<<24|(uint32_t)bytes[5]<<16|(uint32_t)bytes[6]<<8|bytes[7];
        struct retry_frame *frame=&retry_frames[sequence%64];
        if(frame->sequence!=sequence||frame->timestamp!=stamp||frame->deadline==0){memset(frame,0,sizeof(*frame));memcpy(frame->bytes,bytes,172);frame->peer=peer;frame->sequence=sequence;frame->timestamp=stamp;frame->deadline=now+40;}
        if(now>=frame->deadline||frame->attempts>=64){retry_expired++;frame->pending=0;continue;}
        frame->pending=1;frame->next=now+1;
    }
    for(int n=0;n<64;n++){struct retry_frame *frame=&retry_frames[n];if(!frame->pending)continue;
        if(now>=frame->deadline||frame->attempts>=64){frame->pending=0;retry_expired++;continue;}
        if(now<frame->next)continue;
        ssize_t size=sendto(fd,frame->bytes,172,0,(struct sockaddr*)&frame->peer,sizeof(frame->peer));
        frame->attempts++;frame->next=now+1;
        if(size==172){retry_sent++;frame->pending=0;}else{retry_send_errors++;}
    }
}
JNIEXPORT jstring JNICALL Java_eu_siacs_conversations_sip_KeypadRtpTrialTest_retryStats(JNIEnv *env,jclass cls){char text[200];snprintf(text,sizeof(text),"rejected=%llu retried=%llu expired=%llu retrySendErrors=%llu",(unsigned long long)retry_errors,(unsigned long long)retry_sent,(unsigned long long)retry_expired,(unsigned long long)retry_send_errors);return (*env)->NewStringUTF(env,text);}
