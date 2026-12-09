# USB Wifi Monitor — Fase 2: arquitectura nativa e integración Android/Linux

**Fecha:** 6 de diciembre de 2026. **Objeto:** APK 1.3.0, ARM64. **Método:** análisis estático reproducible y contraste con documentación pública. **Estado:** avance parcial, sin ejecución en hardware.

## 1. Resultado ejecutivo

La segunda inspección aporta evidencia mucho más fuerte de que la aplicación emplea el mecanismo USB Host de Android y entrega el acceso al dispositivo mediante un descriptor de archivo. En particular, se encontraron llamadas consecutivas a `UsbManager.openDevice` y `UsbDeviceConnection.getFileDescriptor` en el método ofuscado `Lo4;->g`. La biblioteca nativa importa `ioctl`, `poll`, `read`, `write` y funciones de sincronización. Esto encaja con un backend USB en espacio de usuario. Aún no se ha demostrado la transferencia efectiva de ese descriptor hasta JNI ni identificado la implementación USB completa.

El desarrollador documenta captura WiFi de 2,4 GHz en kernels originales sin root. Esta declaración externa respalda la hipótesis, pero no reemplaza una prueba sobre el teléfono objetivo.

## 2. Integridad del material recibido

Los cuatro APK coinciden por SHA-256 con el informe anterior. Se extrajeron nuevamente los componentes sin ejecutar la aplicación.

| Componente | SHA-256 |
|---|---|
| libwifimon.so | `5c2e7aae0e1334a5661899c3dff0302764530da393085f5d84d6a6d0ed10a1a3` |
| classes.dex | `00621e19a52e76457e57e286f28db75a9bb40d8f631010dfad09fc6d6741010a` |
| base.apk | `eb14cc816364c5114a230549725661f98c9853a052812f3a87f6cdb08380e856` |
| split_config.arm64_v8a.apk | `82dafa39ba8b273573b0215980b7417978497876eb4522c10b415307021fba86` |
| split_config.es.apk | `d2021370af3275e8ff904ff8aa07587b1949d91a980b8adb6e322a0b485b1b63` |
| split_config.xxhdpi.apk | `c4f75c098ae053ec6e664655ec21593a8450abfb4b3948091ac71d69a6bb8cc7` |

## 3. Evidencia DEX nueva

Se recorrieron las tablas de strings, tipos, métodos y class_data_item con un lector estructural propio. Se examinaron unidades de código de 16 bits buscando candidatos a instrucciones invoke. Este escaneo no es un desensamblador general: puede producir falsos positivos al interpretar operandos como opcodes. Para el siguiente fragmento, la coherencia de instrucciones consecutivas refuerza considerablemente la identificación.

Clase `Lo4;`, método `g`, code_item `0x63244`. Los offsets siguientes son unidades de código desde el inicio de las instrucciones, no direcciones virtuales.

| Offset | Palabras DEX | Interpretación |
|---|---|---|
| 0x1c | `206e 044b 0003` | invoke-virtual, método 1099: UsbManager.openDevice |
| 0x1f | `000c` | move-result-object v0 |
| 0x20 | `106e 0448 0000` | invoke-virtual, método 1096: UsbDeviceConnection.getFileDescriptor |
| 0x23 | `000a` | move-result v0 |

La secuencia muestra una apertura USB seguida de recuperación del descriptor entero. No prueba por sí sola que ese entero llegue a libusb ni que se conserve durante toda la sesión. También se identificaron referencias a getDeviceList, hasPermission y requestPermission.

Se confirmaron seis métodos declarados `public static native` (flags 0x109) en WifimonService: a, b, c, d, e, f. El informe anterior enumeró nueve exportaciones JNI; no deben confundirse automáticamente exportaciones ELF con declaraciones DEX. Las tres restantes requieren reconciliación específica.

## 4. Capa nativa: desensamblado AArch64

Herramientas utilizadas: readelf, strings, LLVM objdump y Python estándar. La biblioteca es ELF64 AArch64. Se desensambló el intervalo 0x8e06c–0x8e9c0 y se inspeccionó la función situada en 0x8aa9c.

| Exportación JNI | Dirección | Tamaño (bytes) |
|---|---:|---:|
| a | 0x8e06c | 12 |
| b | 0x8e078 | 264 |
| c | 0x8e180 | 572 |
| d | 0x8e3bc | 808 |
| e | 0x8aa9c | 588 |
| f | 0x8df00 | 364 |
| g | 0x8e788 | 120 |
| h | 0x8e800 | 296 |
| i | 0x8e928 | 152 |

La función a carga un entero global y retorna. La función b contiene escrituras de dos parámetros de 32 bits en posiciones globales, acompañadas por un flujo de control notablemente complejo para una operación simple. Se observan patrones compatibles con ofuscación mediante predicados opacos y aplanamiento de flujo de control. No se ha identificado la herramienta de ofuscación ni reconstruido la semántica de los parámetros. Las funciones d y e contienen llamadas indirectas `blr`, compatibles con despacho por tablas JNI, pero no se resolvieron sus destinos.

### Importaciones relevantes

- Entrada/salida: `ioctl`, `poll`, `select`, `read`, `write`, `close`.
- Concurrencia: `pthread_create`, `pthread_join`, mutex, variables de condición, `eventfd`.
- Archivos: `fopen`, `fdopen`, `fwrite`, `fclose`.
- Memoria: `malloc`, `calloc`, `realloc`, `mmap`, `memcpy`.

No se observó libusb como dependencia dinámica directa. Podría existir un backend enlazado estáticamente o una implementación propia. La presencia de ioctl por sí sola no permite identificar las operaciones concretas ejecutadas.

### Firmware y procesamiento

Las cadenas nativas incluyen `ath9k_htc`, `htc_9271.fw`, `htc_7010.fw`, `%s/htc_%s-%d.%s.0.fw`, `%s/dump.pcap` y referencias a los callbacks AP, Station y SpectralSample. La mención de 7010 no acredita soporte de ese chipset: el filtro y firmware incluidos corresponden al AR9271. No se atribuye todavía procedencia concreta del código a Linux, libusb u otro proyecto.

## 5. Arquitectura reconstruida: niveles de evidencia

```mermaid
flowchart TD
 A[Adaptador USB AR9271] --> B[Android USB Host]
 B --> C[openDevice / getFileDescriptor]
 C -. entrega a JNI por confirmar .-> D[libwifimon.so]
 D -. transporte exacto por confirmar .-> A
 D -. procesamiento por confirmar .-> E[AP / Station / SpectralSample / PCAP]
 E -. integración propuesta .-> F[Cliente Linux / Termux]
```

La aplicación no necesita necesariamente crear una interfaz wlan en el kernel para procesar información de un dispositivo USB. El modelo de permisos de Android permite acceso a dispositivos autorizados individualmente. Esto no significa que Termux o PRoot obtengan acceso automático al mismo descriptor, ni que las herramientas Linux que esperan una interfaz nl80211 funcionen sin adaptación. PRoot no concede privilegios de kernel.

## 6. Repositorio público y estrategia de desarrollo

El repositorio del desarrollador documenta la API externa y contiene una aplicación de ejemplo. No ofrece en su raíz el código fuente completo del controlador propietario. La opción de menor riesgo técnico para un primer prototipo es utilizar la API documentada como backend, manteniendo separada la interfaz de usuario Linux. Una segunda línea de trabajo sería un backend independiente, basado en componentes con licencias compatibles y documentación pública del hardware, sin asumir que el binario analizado puede redistribuirse o reutilizarse libremente.

Arquitectura propuesta para un MVP: servicio Android responsable de permisos y ciclo de vida USB; cliente Linux/Termux responsable de visualización y análisis de datos propios; protocolo de comunicación local autenticado, con control de acceso explícito; formato de datos versionado; mecanismos de cierre ordenado y recuperación ante desconexiones. Esta es una decisión de diseño propuesta, no una característica observada en el APK.

## 7. Plan de validación en laboratorio propio

| Prueba | Criterio de aceptación |
|---|---|
| Enumeración USB | Identificación del adaptador y autorización visible por Android |
| Ciclo de vida | Conexión, desconexión y reconexión sin bloqueo ni descriptor huérfano |
| Funcionamiento sin root | Verificación en dispositivo original, sin escalada ni modificación del kernel |
| Datos de laboratorio | Archivo de prueba generado con infraestructura y dispositivos propios, análisis de formato y consistencia |
| Integración Linux | Cliente recibe información autorizada sin requerir interfaz wlan artificial |
| Rendimiento | Medición reproducible de CPU, memoria, consumo y estabilidad |

No se realizaron estas pruebas. No se ha comprobado inyección de paquetes ni capacidad de crear interfaces de red Linux. El objetivo de esta fase es interoperabilidad y observación autorizada del hardware.

## 8. Limitaciones y pendientes

- JADX, apktool y un decompilador semántico nativo no estaban disponibles; se realizó lectura estructural DEX y desensamblado parcial, no reconstrucción completa de código fuente.
- Falta resolver el flujo del descriptor, destinos de llamadas indirectas y procedencia del backend.
- No se verificó la firma criptográfica del editor ni se ejecutaron APK o firmware.
- No se dispone del teléfono ni del adaptador en el entorno de análisis.
- No se afirma compatibilidad universal, soporte de otros chipsets ni funcionamiento de herramientas Linux convencionales.
- No se generó un controlador ejecutable. La arquitectura propuesta deberá validarse antes de implementarla.

## 9. Referencias verificadas

Consultadas el 6 de diciembre de 2026:

1. [UsbWifiMonitorApi — repositorio del desarrollador](https://github.com/emanuele-f/UsbWifiMonitorApi). README: alcance de la aplicación, API y ejemplo.
2. [Android Developers — USB host overview](https://developer.android.com/develop/connectivity/usb/host). Modelo de enumeración, autorización y comunicación USB.
3. [Android Developers — UsbDeviceConnection](https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection). Contrato público de conexión USB y descriptor de archivo.
4. Material primario: `usbwifimon-analysis.tar.gz`, entregado por el usuario; informe previo `Informe_USB_Wifi_Monitor.md`.

## 10. Evidencia adicional del desensamblado

Los extractos siguientes se incluyen para permitir comprobar las observaciones sin confundir instrucciones de máquina con código fuente recuperado.

```asm

libwifimon.so:	file format elf64-littleaarch64

Disassembly of section .text:

000000000008e06c <Java_com_usbwifimon_app_WifimonService_a>:
   8e06c: 90000e28     	adrp	x8, 0x252000
   8e070: b94b9100     	ldr	w0, [x8, #0xb90]
   8e074: d65f03c0     	ret

000000000008e078 <Java_com_usbwifimon_app_WifimonService_b>:
   8e078: d10043ff     	sub	sp, sp, #0x10
   8e07c: d0000dec     	adrp	x12, 0x24c000 <_ZTISt10bad_typeid+0x58>
   8e080: f941a98c     	ldr	x12, [x12, #0x350]
   8e084: d0000dee     	adrp	x14, 0x24c000 <_ZTISt10bad_typeid+0x58>
   8e088: f941adce     	ldr	x14, [x14, #0x358]
   8e08c: 528de808     	mov	w8, #0x6f40             // =28480
   8e090: b940018f     	ldr	w15, [x12]

```

**Conclusión:** el nuevo hallazgo central es la recuperación explícita del descriptor USB desde Android. La unión con el backend nativo sigue siendo la hipótesis principal que deberá probarse.
