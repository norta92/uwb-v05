# Universal WiFi Bridge v0.5.0 — experimental AR9271 boot

Actualización incremental de v0.4. Conserva MediaTek (consulta Netlink y snapshot Goldfinch) y añade inicialización USB AR9271 de firmware volátil, con validación del mensaje HTC READY. **No es aún un driver monitor completo**. No ejecuta comandos RF, no modifica NVRAM ni desasocia drivers del kernel. No incluye firmware ni código propietario.

## Termux

```sh
pkg install clang python termux-api
mkdir -p ~/uwb-v05
 tar -xzf /sdcard/Download/universal-wifi-bridge-v0.5.tar.gz -C ~/uwb-v05 --strip-components=1
cd ~/uwb-v05
sh build.sh
python3 dual.py audit
```

Termux:API debe estar instalado y autorizado. Con la TP-Link v1 conectada por OTG:

```sh
python3 dual.py usb-list
python3 dual.py usb-identify
```

Para iniciar el firmware, conseguir **htc_9271-1.4.0.fw** de la distribución oficial linux-firmware, verificar su procedencia e integridad y guardarlo como `firmware/htc_9271-1.4.0.fw` dentro del proyecto. No utilizar firmware arbitrario. Desconectar y volver a conectar el adaptador antes del ensayo; no tener otra app o driver utilizándolo. El programa solicita acceso USB y reclama la interfaz sin forzar su liberación. La carga es en RAM y puede requerir desconexión física para reiniciar el adaptador.

```sh
mkdir -p firmware
# Copiar el archivo oficial ya verificado a firmware/htc_9271-1.4.0.fw
python3 dual.py usb-boot
```

`htc_ready` significa que se recibió y validó un mensaje de inicialización HTC, no que exista captura monitor. El parser es deliberadamente estricto y puede rechazar variantes; un timeout no demuestra incompatibilidad. El firmware no se verifica criptográficamente dentro del programa: es responsabilidad del operador seleccionar y verificar el archivo oficial. No ejecutar boot desde dos procesos a la vez.

## Goldfinch: comparación del mismo binario Netlink

Desde Termux, tras compilar en Android:

```sh
cp probe /sdcard/Download/uwb-probe
cp goldfinch-native.sh goldfinch-export.sh /sdcard/Download/
```

Desde Goldfinch, si el shell puede escribir y ejecutar en /data/local/tmp:

```sh
cp /sdcard/Download/uwb-probe /data/local/tmp/uwb-probe
chmod 700 /data/local/tmp/uwb-probe
sh /sdcard/Download/goldfinch-native.sh
```

Desde Termux: `python3 dual.py snapshot`. El snapshot no está autenticado y no es un agente IPC. La comparación usa el mismo ejecutable, con el contexto real de cada entorno. No elude permisos. El backend USB usa Termux:API, no se supone que Goldfinch pueda obtener el descriptor de esa aplicación.

## Pruebas y límites

11 pruebas Python heredadas y prueba C simulada del cargador: secuencia de bloques, terminación, escritura corta y parser HTC READY. Compilado con Clang C17 en Linux x86_64; pendiente de compilación Android de esta versión y ensayo USB real. La inicialización de servicios HTC/WMI, configuración RF, recepción 802.11 y exportación PCAP siguen pendientes. No se ha demostrado modo monitor interno ni externo.

## Referencias

- https://raw.githubusercontent.com/torvalds/linux/master/drivers/net/wireless/ath/ath9k/hif_usb.c
- https://raw.githubusercontent.com/torvalds/linux/master/drivers/net/wireless/ath/ath9k/htc_hst.h
- https://github.com/qca/open-ath9k-htc-firmware
- https://git.kernel.org/pub/scm/linux/kernel/git/firmware/linux-firmware.git/tree/ath9k_htc/
- https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection
- https://raw.githubusercontent.com/termux/termux-api-package/master/scripts/termux-usb.in
- Informes de análisis de APK en evidence/: se reutiliza el patrón de descriptor autorizado, no la biblioteca propietaria. La transferencia del descriptor de la APK a JNI sigue sin verificarse.
