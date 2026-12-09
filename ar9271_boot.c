/* AR9271 experimental volatile boot. Protocol reference: Linux ath9k/hif_usb.c, htc_hst.h.
 * Independent implementation; no kernel driver detach, flash writes or RF commands. */
#include <errno.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>
#include <unistd.h>
#define LIMIT (512u*1024u)
static unsigned le(const unsigned char *p){return p[0]|((unsigned)p[1]<<8);}
static unsigned be(const unsigned char *p){return ((unsigned)p[0]<<8)|p[1];}
static int fail(const char *s,int e){printf("{\"backend\":\"ar9271\",\"status\":\"error\",\"stage\":\"%s\",\"errno\":%d}\n",s,e);return 1;}
static int ctrl(int fd,unsigned type,unsigned req,unsigned value,void *buf,unsigned n){struct usbdevfs_ctrltransfer c={.bRequestType=type,.bRequest=req,.wValue=value,.wIndex=0,.wLength=n,.timeout=2000,.data=buf};return ioctl(fd,USBDEVFS_CONTROL,&c);}
static int ready(const unsigned char *p,size_t n){return n>=16&&p[0]==0&&p[1]==0&&be(p+2)==8&&n==16&&be(p+8)==1&&be(p+10)>0&&be(p+12)>0&&p[14]>0;}
typedef int (*sendfn)(void *,unsigned,unsigned,const unsigned char *,unsigned);
static int upload(const unsigned char *p,size_t n,sendfn send,void *ctx){if(!n||n>LIMIT)return EINVAL;for(size_t off=0;off<n;){unsigned k=(unsigned)(n-off>4096?4096:n-off);int r=send(ctx,0x30,(0x501000u+(unsigned)off)>>8,p+off,k);if(r<0)return errno?errno:EIO;if((unsigned)r!=k)return EIO;off+=k;}int r=send(ctx,0x31,0x9030,NULL,0);return r==0?0:r<0&&errno?errno:EIO;}
static int real_send(void *ctx,unsigned req,unsigned value,const unsigned char *p,unsigned n){return ctrl(*(int*)ctx,0x40,req,value,(void*)p,n);}
struct mock {unsigned count;int short_write;};
static int fake(void *v,unsigned r,unsigned a,const unsigned char *p,unsigned n){struct mock *m=v;unsigned i=m->count++;if(i==0&&r==0x30&&a==0x5010&&p&&n==4096)return m->short_write?4095:4096;if(i==1&&r==0x30&&a==0x5020&&p&&n==1)return 1;if(i==2&&r==0x31&&a==0x9030&&!p&&!n)return 0;errno=EINVAL;return -1;}
static int selftest(void){unsigned char p[4097]={0};struct mock m={0};unsigned char msg[16]={0,0,0,8,0,0,0,0,0,1,0,4,1,0,8,0};if(upload(p,sizeof p,fake,&m)||m.count!=3||!ready(msg,16)||ready(msg,15))return 1;m=(struct mock){.short_write=1};if(upload(p,sizeof p,fake,&m)!=EIO||m.count!=1)return 1;puts("AR9271 mock boot PASS");return 0;}
int main(int argc,char **argv){if(argc==2&&!strcmp(argv[1],"--selftest"))return selftest();if(argc!=2)return fail("argument",EINVAL);char *end;errno=0;long val=strtol(argv[1],&end,10);if(errno||end==argv[1]||*end||val<0||val>INT_MAX)return fail("fd",EINVAL);int fd=(int)val;unsigned char d[18];int r=ctrl(fd,0x80,6,0x100,d,sizeof d);if(r<0)return fail("device_descriptor",errno);if(r!=18||d[0]!=18||d[1]!=1||le(d+8)!=0xcf3||le(d+10)!=0x9271)return fail("identity",ENODEV);
/* Require the caller to supply a verified official image explicitly. */
const char *path=getenv("AR9271_FIRMWARE");if(!path)return fail("firmware_path",ENOENT);FILE *f=fopen(path,"rb");if(!f)return fail("firmware_open",errno);unsigned char *fw=malloc(LIMIT+1);if(!fw){fclose(f);return fail("alloc",ENOMEM);}size_t n=fread(fw,1,LIMIT+1,f);int bad=ferror(f);fclose(f);if(bad||!n||n>LIMIT){free(fw);return fail("firmware_size",EINVAL);}
unsigned char h[9], cfg[4096];r=ctrl(fd,0x80,6,0x200,h,9);if(r!=9||h[1]!=2||le(h+2)<9||le(h+2)>sizeof cfg){free(fw);return fail("config_header",r<0?errno:EBADMSG);}unsigned size=le(h+2);r=ctrl(fd,0x80,6,0x200,cfg,size);if(r!=(int)size){free(fw);return fail("config_descriptor",r<0?errno:EBADMSG);}int iface=-1,cur=-1;for(unsigned i=0;i+2<=size;){unsigned k=cfg[i];if(k<2||i+k>size){free(fw);return fail("config_format",EBADMSG);}if(cfg[i+1]==4&&k>=9)cur=cfg[i+3]==0?cfg[i+2]:-1;if(cfg[i+1]==5&&k>=7&&cur>=0&&cfg[i+2]==0x83&&(cfg[i+3]&3)==3)iface=cur;i+=k;}if(iface<0){free(fw);return fail("control_endpoint",ENODEV);}unsigned claim=(unsigned)iface;if(ioctl(fd,USBDEVFS_CLAIMINTERFACE,&claim)<0){int e=errno;free(fw);return fail("claim_interface",e);}int e=upload(fw,n,real_send,&fd);free(fw);if(e){ioctl(fd,USBDEVFS_RELEASEINTERFACE,&claim);return fail("firmware_upload",e);}unsigned char packet[512];struct usbdevfs_bulktransfer bulk={.ep=0x83,.len=sizeof packet,.timeout=5000,.data=packet};r=ioctl(fd,USBDEVFS_BULK,&bulk);e=errno;ioctl(fd,USBDEVFS_RELEASEINTERFACE,&claim);if(r<0)return fail("htc_ready_read",e);if(!ready(packet,(size_t)r))return fail("htc_ready_format",EBADMSG);printf("{\"backend\":\"ar9271\",\"status\":\"htc_ready\",\"firmware_bytes\":%zu,\"credits\":%u,\"credit_size\":%u,\"monitor_verified\":false}\n",n,be(packet+10),be(packet+12));return 0;}
