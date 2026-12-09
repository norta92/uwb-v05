#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>
static int failure(const char *stage,int err){printf("{\"backend\":\"ar9271\",\"status\":\"error\",\"stage\":\"%s\",\"errno\":%d}\n",stage,err);return 1;}
static int descriptor(int fd,unsigned char *buf,unsigned len){struct usbdevfs_ctrltransfer req={.bRequestType=0x80,.bRequest=6,.wValue=0x0100,.wIndex=0,.wLength=len,.timeout=2000,.data=buf};return ioctl(fd,USBDEVFS_CONTROL,&req);}
int main(int argc,char **argv){if(argc!=2)return failure("argument",EINVAL);char *end;errno=0;long n=strtol(argv[1],&end,10);if(errno||end==argv[1]||*end||n<0||n>INT_MAX)return failure("argument",EINVAL);unsigned char b[18]={0};int got=descriptor((int)n,b,sizeof b);if(got<0)return failure("get_descriptor",errno);if(got!=18||b[0]!=18||b[1]!=1)return failure("descriptor_format",EBADMSG);unsigned vid=b[8]|(b[9]<<8),pid=b[10]|(b[11]<<8);int match=vid==0x0cf3&&pid==0x9271;printf("{\"backend\":\"ar9271\",\"status\":\"%s\",\"vid\":%u,\"pid\":%u,\"transport_verified\":true,\"monitor_verified\":false,\"capture_implemented\":false}\n",match?"identified":"different_device",vid,pid);return match?0:2;}
