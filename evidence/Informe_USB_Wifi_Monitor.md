# USB Wifi Monitor — Informe técnico de análisis estático

**Fecha:** 6 de diciembre de 2026. **Paquete:** `com.usbwifimon.app`. **Versión:** 1.3.0 (versionCode 5).

## 1. Resumen ejecutivo

El conjunto contiene una aplicación Android con código DEX y una biblioteca nativa AArch64 `libwifimon.so`. El firmware incluido corresponde a `ath9k_htc/htc_9271-1.4.0.fw`. El filtro USB declara vendor ID `0x0cf3` y product ID `0x9271`, evidencia directa de soporte previsto para Atheros AR9271. No se demuestra soporte para otros chipsets. Se identificaron modelos de datos de puntos de acceso, estaciones y muestras espectrales, así como referencias a archivos PCAP. La aplicación tiene un servicio Android dedicado con nueve exportaciones JNI. No se ejecutó el APK ni se conectó hardware.

## 2. Inventario e integridad

| APK | Bytes | SHA-256 | Integridad ZIP |
|---|---:|---|---|
| `base.apk` | 3138475 | `eb14cc816364c5114a230549725661f98c9853a052812f3a87f6cdb08380e856` | OK |
| `split_config.arm64_v8a.apk` | 2437343 | `82dafa39ba8b273573b0215980b7417978497876eb4522c10b415307021fba86` | OK |
| `split_config.es.apk` | 32978 | `d2021370af3275e8ff904ff8aa07587b1949d91a980b8adb6e322a0b485b1b63` | OK |
| `split_config.xxhdpi.apk` | 49456 | `c4f75c098ae053ec6e664655ec21593a8450abfb4b3948091ac71d69a6bb8cc7` | OK |

La comprobación CRC y los hashes identifican los archivos analizados; no equivalen a verificación criptográfica de la firma del editor.

## 3. Arquitectura y requisitos

- SDK mínimo 32 (Android 12L); SDK objetivo y de compilación 37, según manifiesto.
- Splits ABI ARM64, idioma español y densidad xxhdpi. Los splits no contienen código DEX propio según sus manifiestos.
- `MainActivity`: actividad principal exportada; recibe también el evento USB_DEVICE_ATTACHED.
- `CaptureCtrl`: actividad exportada con métodos de ciclo de vida.
- `OnBoardingActivity`: interfaz de introducción.
- `WifimonService`: servicio no exportado, tipo foreground `connectedDevice` (0x10).
- `AP`, `Station`, `SpectralSample`: estructuras de datos presentes en DEX.
- AndroidX, AppIntro y ProfileInstaller: referencias detectadas; no se determinaron versiones exactas.

```mermaid
flowchart TD
    U[Adaptador USB AR9271] --- A[Android USB / permiso]
    A -. integración probable .- S[WifimonService]
    M[MainActivity / CaptureCtrl] -. relación probable .- S
    S --- J[libwifimon.so / JNI]
    J -. flujo por validar .- D[AP / Station / SpectralSample / PCAP]
```

Las aristas discontinuas representan relaciones inferidas, no un grafo de llamadas reconstruido.

## 4. USB y firmware

El recurso binario `res/xml/device_filter.xml` contiene un elemento `usb-device` con `vendor-id=3315` y `product-id=37489` (0x0cf3:0x9271). El recurso `res/raw/firmware.zip` contiene exactamente el archivo de firmware `firmware/ath9k_htc/htc_9271-1.4.0.fw` y sus directorios. Las cadenas DEX incluyen `com.android.example.USB_PERMISSION`, `USB_DEVICE_ATTACHED`, `USB_DEVICE_DETACHED`, `Could not unpack firmware`, `Permission granted` y `Permission denied for device`.

Estas evidencias son coherentes con un mecanismo de autorización USB de Android y manejo de firmware propio. No se ha demostrado cómo se abre el dispositivo, qué endpoints utiliza, cómo se transfiere el firmware ni si se emplea un descriptor de archivo entregado desde Java al código nativo. Tampoco se ha demostrado que la ejecución prescinda de root.

## 5. Capa nativa

ELF64 little-endian, AArch64, tipo DYN. Dependencias dinámicas directas: `liblog.so`, `libm.so`, `libdl.so`, `libc.so`. No aparece libusb como dependencia dinámica directa; eso no permite descartar integración estática u otras formas de acceso USB. La nota Android contiene API 23 y NDK r25, build 8775105; esto describe la biblioteca, no el SDK mínimo de la aplicación. Build ID `b8595bdcf5cf8292ed7157dea15329469c9a72c2`. Se observa BIND_NOW.

Las nueve funciones JNI exportadas se enumeran en el apéndice. Los nombres cortos a–i no permiten determinar su semántica de forma fiable. Los métodos DEX `handleAp`, `handleStation`, `handleSpectralSample`, `idleAp`, `idleStation` son candidatos a callbacks; no se reconstruyó su flujo completo.

## 6. Captura y modo monitor

Se identificaron las cadenas `dump.pcap`, `pcap_name`, `/UsbWifiMonitor/` y `%s/dump.pcap`, junto con modelos AP/Station y muestras espectrales. Esto respalda la presencia de funcionalidad relacionada con captura y procesamiento de datos WiFi. No demuestra el formato de enlace PCAP, presencia de radiotap, activación efectiva del modo monitor, capacidad de inyección ni secuencia de cambios de canal.

## 7. Permisos y superficie Android

El manifiesto base declara FOREGROUND_SERVICE, FOREGROUND_SERVICE_CONNECTED_DEVICE, WRITE_CLIPS, WRITE_EXTERNAL_STORAGE, WAKE_LOCK y un permiso interno de nivel signature para receptores dinámicos. Las referencias a ubicación y notificaciones en DEX no equivalen a permisos declarados. La actividad CaptureCtrl está exportada: conviene revisar validación de intents y extras antes de evaluar cualquier riesgo. No se ha confirmado vulnerabilidad alguna. El permiso de almacenamiento legado puede tener restricciones en Android moderno.

## 8. Referencia de proyecto

El DEX contiene la URL `https://github.com/emanuele-f/UsbWifiMonitorApi`. Es una referencia incrustada, no prueba de correspondencia exacta entre la biblioteca compilada y una versión del repositorio. No se consultó ni verificó dicho repositorio en este análisis.

## 9. Límites y próximas comprobaciones

Se utilizó lectura estructural de ZIP, DEX y Android Binary XML, extracción de cadenas y `readelf`. No estaban disponibles JADX ni apktool en el entorno; no se realizó decompilación Java completa, desensamblado semántico ARM64, verificación de firmas ni análisis dinámico. Por tanto no se atribuyen implementaciones a funciones ofuscadas sin evidencia. Para completar el estudio: reconstruir grafo de llamadas Java/JNI, verificar firma, comparar el código fuente de referencia con el binario y comprobar funcionamiento con un AR9271 propio en un entorno autorizado, incluyendo estabilidad, permisos y validez de los archivos de captura.

## Apéndice A. Evidencia DEX y manifiestos

Salida del extractor local (incluye referencias de métodos, no necesariamente métodos definidos; valores AXML numéricos en hexadecimal).

```text
DEX b'dex\n035\x00' strings 11808 types 2170 methods 13546 classes 1424
CLASS Lcom/usbwifimon/app/CaptureCtrl;
CLASS Lcom/usbwifimon/app/MainActivity;
CLASS Lcom/usbwifimon/app/OnBoardingActivity$a;
CLASS Lcom/usbwifimon/app/OnBoardingActivity;
CLASS Lcom/usbwifimon/app/WifimonService;
CLASS Lcom/usbwifimon/app/model/AP;
CLASS Lcom/usbwifimon/app/model/SpectralSample;
CLASS Lcom/usbwifimon/app/model/Station;
CLASS Lcom/usbwifimon/app/views/MyNumberPicker;
METHOD Lcom/usbwifimon/app/CaptureCtrl; <init> ()V
METHOD Lcom/usbwifimon/app/CaptureCtrl; a (Z)V
METHOD Lcom/usbwifimon/app/CaptureCtrl; b ()V
METHOD Lcom/usbwifimon/app/CaptureCtrl; d ()V
METHOD Lcom/usbwifimon/app/CaptureCtrl; g (Z)V
METHOD Lcom/usbwifimon/app/CaptureCtrl; onCreate (Landroid/os/Bundle;)V
METHOD Lcom/usbwifimon/app/CaptureCtrl; onDestroy ()V
METHOD Lcom/usbwifimon/app/CaptureCtrl; onStart ()V
METHOD Lcom/usbwifimon/app/MainActivity; <init> ()V
METHOD Lcom/usbwifimon/app/MainActivity; dispatchTouchEvent (Landroid/view/MotionEvent;)Z
METHOD Lcom/usbwifimon/app/MainActivity; k ()V
METHOD Lcom/usbwifimon/app/MainActivity; onCreate (Landroid/os/Bundle;)V
METHOD Lcom/usbwifimon/app/MainActivity; onCreateOptionsMenu (Landroid/view/Menu;)Z
METHOD Lcom/usbwifimon/app/MainActivity; onOptionsItemSelected (Landroid/view/MenuItem;)Z
METHOD Lcom/usbwifimon/app/OnBoardingActivity$a; <init> ()V
METHOD Lcom/usbwifimon/app/OnBoardingActivity$a; getLayoutId ()I
METHOD Lcom/usbwifimon/app/OnBoardingActivity$a; m (Ljava/lang/String;Landroid/text/Spanned;I)Lcom/usbwifimon/app/OnBoardingActivity$a;
METHOD Lcom/usbwifimon/app/OnBoardingActivity$a; onCreateView (Landroid/view/LayoutInflater;Landroid/view/ViewGroup;Landroid/os/Bundle;)Landroid/view/View;
METHOD Lcom/usbwifimon/app/OnBoardingActivity; <init> ()V
METHOD Lcom/usbwifimon/app/OnBoardingActivity; onCreate (Landroid/os/Bundle;)V
METHOD Lcom/usbwifimon/app/OnBoardingActivity; onDonePressed (Landroidx/fragment/app/Fragment;)V
METHOD Lcom/usbwifimon/app/WifimonService; <clinit> ()V
METHOD Lcom/usbwifimon/app/WifimonService; <init> ()V
METHOD Lcom/usbwifimon/app/WifimonService; a ()I
METHOD Lcom/usbwifimon/app/WifimonService; b ()V
METHOD Lcom/usbwifimon/app/WifimonService; b (II)V
METHOD Lcom/usbwifimon/app/WifimonService; c ()I
METHOD Lcom/usbwifimon/app/WifimonService; c (La;)V
METHOD Lcom/usbwifimon/app/WifimonService; d (Ljava/lang/String;)Ljava/lang/String;
METHOD Lcom/usbwifimon/app/WifimonService; e (Lcom/usbwifimon/app/WifimonService;Ljava/lang/String;Ljava/lang/String;IZI)V
METHOD Lcom/usbwifimon/app/WifimonService; f ()V
METHOD Lcom/usbwifimon/app/WifimonService; g ()Landroid/app/Notification;
METHOD Lcom/usbwifimon/app/WifimonService; h ()Z
METHOD Lcom/usbwifimon/app/WifimonService; handleAp (Lcom/usbwifimon/app/model/AP;)V
METHOD Lcom/usbwifimon/app/WifimonService; handleSpectralSample (Lcom/usbwifimon/app/model/SpectralSample;)V
METHOD Lcom/usbwifimon/app/WifimonService; handleStation (Lcom/usbwifimon/app/model/Station;)V
METHOD Lcom/usbwifimon/app/WifimonService; i (La;)V
METHOD Lcom/usbwifimon/app/WifimonService; idleAp (Ljava/lang/String;)V
METHOD Lcom/usbwifimon/app/WifimonService; idleStation (Ljava/lang/String;)V
METHOD Lcom/usbwifimon/app/WifimonService; j ()V
METHOD Lcom/usbwifimon/app/WifimonService; onBind (Landroid/content/Intent;)Landroid/os/IBinder;
METHOD Lcom/usbwifimon/app/WifimonService; onCreate ()V
METHOD Lcom/usbwifimon/app/WifimonService; onDestroy ()V
METHOD Lcom/usbwifimon/app/WifimonService; onStartCommand (Landroid/content/Intent;II)I
METHOD Lcom/usbwifimon/app/model/AP; <init> (Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IIJJJJJIIDD)V
METHOD Lcom/usbwifimon/app/model/AP; a (Lcom/usbwifimon/app/model/AP;)V
METHOD Lcom/usbwifimon/app/model/SpectralSample; <init> (JDII[D[D)V
METHOD Lcom/usbwifimon/app/model/Station; <init> (Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IJJJJJI)V
METHOD Lcom/usbwifimon/app/views/MyNumberPicker; <init> (Landroid/content/Context;Landroid/util/AttributeSet;)V
STRINGS
/UsbWifiMonitor
/UsbWifiMonitor/
/firmware
:WifimonService
ARG_BUNDLE_PERMISSION_MAP
Can't insert content from IME; requestPermission() failed
Could not unpack firmware
Landroid/view/DragAndDropPermissions;
Lcom/github/appintro/internal/PermissionWrapper$Companion;
Lcom/github/appintro/internal/PermissionWrapper;
Lcom/usbwifimon/app/CaptureCtrl;
Lcom/usbwifimon/app/MainActivity;
Lcom/usbwifimon/app/OnBoardingActivity$a;
Lcom/usbwifimon/app/OnBoardingActivity;
Lcom/usbwifimon/app/WifimonService;
Lcom/usbwifimon/app/model/AP;
Lcom/usbwifimon/app/model/SpectralSample;
Lcom/usbwifimon/app/model/Station;
Lcom/usbwifimon/app/views/MyNumberPicker;
MissingPermission
No device in permission request
No permissions were requested for 
PERMISSIONS_REQUEST_ALL_PERMISSIONS
Permission denied for device 
Permission granted
Permission request for permissions 
Permission request result delivered for unknown Fragment 
PermissionWrapper(permissions=
RequestPermissions
Requesting Permissions on 
Super calls with default arguments not supported in this target, function: askForPermissions
WifimonService
access$isPermissionSlide
access$requestPermissions
access$shouldRequestPermission
android.hardware.usb.action.USB_DEVICE_ATTACHED
android.hardware.usb.action.USB_DEVICE_DETACHED
android.permission.ACCESS_COARSE_LOCATION
android.permission.ACCESS_FINE_LOCATION
android.permission.POST_NOTIFICATIONS
android.permission.WRITE_EXTERNAL_STORAGE
androidx.activity.result.contract.action.REQUEST_PERMISSIONS
androidx.activity.result.contract.extra.PERMISSIONS
androidx.activity.result.contract.extra.PERMISSION_GRANT_RESULTS
askForPermissions
askForPermissions$default
checkPermission
checkSelfPermission
com.android.example.USB_PERMISSION
com.usbwifimon.app
com.usbwifimon.app.CaptureStatus
dump.pcap
getPermissions
handleDeniedPermission
hasPermission
https://github.com/emanuele-f/UsbWifiMonitorApi
isPermissionSlide
null cannot be cast to non-null type com.github.appintro.internal.PermissionWrapper
onRequestPermissionsResult
onUserDeniedPermission
onUserDisabledPermission
onUserRequestedPermissionsDialog
pcap_name
permission
permission must be non-null
permissionMap
permissionToOp
permissions
permissionsMap
requestDragAndDropPermissions
requestPermission
requestPermissions
setPermissionSlide
setPermissions
shouldRequestPermission
shouldShowRequestPermissionRationale
validateRequestPermissionsRequestCode
wifimon

MANIFEST split_config.es.apk_AndroidManifest.xml
manifest versionCode=0x5 splitTypes= package=com.usbwifimon.app split=config.es
application hasCode=0x0 extractNativeLibs=0x0
meta-data name=com.android.vending.derived.apk.id value=0x4
uses-sdk minSdkVersion=0x20

MANIFEST split_config.arm64_v8a.apk_AndroidManifest.xml
manifest versionCode=0x5 splitTypes=base__abi package=com.usbwifimon.app split=config.arm64_v8a
application hasCode=0x0 extractNativeLibs=0x0
meta-data name=com.android.vending.derived.apk.id value=0x4
uses-sdk minSdkVersion=0x20

MANIFEST base.apk_AndroidManifest.xml
manifest versionCode=0x5 versionName=1.3.0 compileSdkVersion=0x25 compileSdkVersionCodename=17 requiredSplitTypes=base__abi,base__density splitTypes= package=com.usbwifimon.app platformBuildVersionCode=0x25 platformBuildVersionName=0x11
uses-sdk minSdkVersion=0x20 targetSdkVersion=0x25
uses-permission name=android.permission.FOREGROUND_SERVICE
uses-permission name=android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE
uses-permission name=android.permission.WRITE_CLIPS
uses-permission name=android.permission.WRITE_EXTERNAL_STORAGE
uses-permission name=android.permission.WAKE_LOCK
permission name=com.usbwifimon.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION protectionLevel=0x2
uses-permission name=com.usbwifimon.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
application theme=0x7f120378 label=0x7f110024 icon=0x7f0e0000 allowBackup=0xffffffff supportsRtl=0xffffffff extractNativeLibs=0x0 directBootAware=0xffffffff roundIcon=0x7f0e0001 appComponentFactory=androidx.core.app.CoreComponentFactory
activity name=com.usbwifimon.app.MainActivity exported=0xffffffff launchMode=0x2 configChanges=0xda0
intent-filter 
action name=android.intent.action.MAIN
category name=android.intent.category.LAUNCHER
intent-filter 
action name=android.hardware.usb.action.USB_DEVICE_ATTACHED
meta-data name=android.hardware.usb.action.USB_DEVICE_ATTACHED resource=0x7f140000
activity theme=0x7f12037a name=com.usbwifimon.app.CaptureCtrl exported=0xffffffff launchMode=0x1
activity name=com.usbwifimon.app.OnBoardingActivity
service name=com.usbwifimon.app.WifimonService exported=0x0 foregroundServiceType=0x10
provider name=androidx.startup.InitializationProvider exported=0x0 authorities=com.usbwifimon.app.androidx-startup
meta-data name=androidx.emoji2.text.EmojiCompatInitializer value=androidx.startup
meta-data name=androidx.lifecycle.ProcessLifecycleInitializer value=androidx.startup
meta-data name=androidx.profileinstaller.ProfileInstallerInitializer value=androidx.startup
uses-library name=androidx.window.extensions required=0x0
uses-library name=androidx.window.sidecar required=0x0
receiver name=androidx.profileinstaller.ProfileInstallReceiver permission=android.permission.DUMP enabled=0xffffffff exported=0xffffffff directBootAware=0x0
intent-filter 
action name=androidx.profileinstaller.action.INSTALL_PROFILE
intent-filter 
action name=androidx.profileinstaller.action.SKIP_FILE
intent-filter 
action name=androidx.profileinstaller.action.SAVE_PROFILE
intent-filter 
action name=androidx.profileinstaller.action.BENCHMARK_OPERATION
meta-data name=com.android.vending.splits.required value=0xffffffff
meta-data name=com.android.stamp.source value=https://play.google.com/store
meta-data name=com.android.stamp.type value=STAMP_TYPE_DISTRIBUTION_APK
meta-data name=com.android.vending.splits resource=0x7f140006
meta-data name=com.android.vending.derived.apk.id value=0x4

MANIFEST split_config.xxhdpi.apk_AndroidManifest.xml
manifest versionCode=0x5 splitTypes=base__density package=com.usbwifimon.app split=config.xxhdpi
application hasCode=0x0 extractNativeLibs=0x0
meta-data name=com.android.vending.derived.apk.id value=0x4
uses-sdk minSdkVersion=0x20

```

## Apéndice B. ELF y exportaciones JNI

```text
ELF Header:
  Magic:   7f 45 4c 46 02 01 01 00 00 00 00 00 00 00 00 00 
  Class:                             ELF64
  Data:                              2's complement, little endian
  Version:                           1 (current)
  OS/ABI:                            UNIX - System V
  ABI Version:                       0
  Type:                              DYN (Shared object file)
  Machine:                           AArch64
  Version:                           0x1
  Entry point address:               0x88980
  Start of program headers:          64 (bytes into file)
  Start of section headers:          2408296 (bytes into file)
  Flags:                             0x0
  Size of this header:               64 (bytes)
  Size of program headers:           56 (bytes)
  Number of program headers:         9
  Size of section headers:           64 (bytes)
  Number of section headers:         26
  Section header string table index: 25

Dynamic section at offset 0x248060 contains 28 entries:
  Tag        Type                         Name/Value
 0x0000000000000001 (NEEDED)             Shared library: [liblog.so]
 0x0000000000000001 (NEEDED)             Shared library: [libm.so]
 0x0000000000000001 (NEEDED)             Shared library: [libdl.so]
 0x0000000000000001 (NEEDED)             Shared library: [libc.so]
 0x000000000000000e (SONAME)             Library soname: [libwifimon.so]
 0x000000000000001e (FLAGS)              BIND_NOW
 0x000000006ffffffb (FLAGS_1)            Flags: NOW
 0x0000000000000007 (RELA)               0x384c8
 0x0000000000000008 (RELASZ)             94128 (bytes)
 0x0000000000000009 (RELAENT)            24 (bytes)
 0x000000006ffffff9 (RELACOUNT)          1410
 0x0000000000000017 (JMPREL)             0x4f478
 0x0000000000000002 (PLTRELSZ)           9888 (bytes)
 0x0000000000000003 (PLTGOT)             0x24de90
 0x0000000000000014 (PLTREL)             RELA
 0x0000000000000006 (SYMTAB)             0x2f8
 0x000000000000000b (SYMENT)             24 (bytes)
 0x0000000000000005 (STRTAB)             0x1d8b0
 0x000000000000000a (STRSZ)              109591 (bytes)
 0x000000006ffffef5 (GNU_HASH)           0x174f0
 0x0000000000000019 (INIT_ARRAY)         0x24c058
 0x000000000000001b (INIT_ARRAYSZ)       8 (bytes)
 0x000000000000001a (FINI_ARRAY)         0x24c048
 0x000000000000001c (FINI_ARRAYSZ)       16 (bytes)
 0x000000006ffffff0 (VERSYM)             0x15820
 0x000000006ffffffe (VERNEED)            0x17490
 0x000000006fffffff (VERNEEDNUM)         3
 0x0000000000000000 (NULL)               0x0

Displaying notes found in: .note.android.ident
  Owner                Data size 	Description
  Android              0x00000084	NT_VERSION (version)
   description data: 17 00 00 00 72 32 35 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 38 37 37 35 31 30 35 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 

Displaying notes found in: .note.gnu.build-id
  Owner                Data size 	Description
  GNU                  0x00000014	NT_GNU_BUILD_ID (unique build ID bitstring)
    Build ID: b8595bdcf5cf8292ed7157dea15329469c9a72c2

  3011: 000000000008e06c    12 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_a
  3018: 000000000008e078   264 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_b
  3021: 000000000008e180   572 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_c
  3025: 000000000008e3bc   808 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_d
  3032: 000000000008aa9c   588 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_e
  3039: 000000000008df00   364 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_f
  3043: 000000000008e788   120 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_g
  3048: 000000000008e800   296 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_h
  3052: 000000000008e928   152 FUNC    GLOBAL DEFAULT   14 Java_com_usbwifimon_app_WifimonService_i
```
