package org.uwb.radio;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.widget.*;
import android.graphics.Color;
import java.util.concurrent.*;
import java.time.Instant;
import java.io.*;

public final class MainActivity extends Activity {
    private static final String PERMISSION="org.uwb.radio.USB_PERMISSION";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private UsbManager usb;
    private WifiManager wifi;
    private TextView inventory, output;
    private Spinner selector;
    private Switch reconnect;
    private boolean busy, active, requesting;
    private int lastId=-1;
    private final Runnable poll=new Runnable(){
        public void run(){ if(!active)return; refresh(); handler.postDelayed(this,2000); }
    };
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            if(PERMISSION.equals(i.getAction())){
                requesting=false;
                UsbDevice d=i.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
                if(d!=null && usb.hasPermission(d)) {log("PASS USB permission"); start(d);}
                else log("BLOCKED USB permission denied or device detached");
            } else {
                log("USB topology changed");
                refresh();
            }
        }
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        usb=getSystemService(UsbManager.class);wifi=getApplicationContext().getSystemService(WifiManager.class);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,48,24,24);
        TextView title=new TextView(this);title.setText("Universal WiFi Bridge");title.setTextSize(25);root.addView(title);
        inventory=new TextView(this);root.addView(inventory);
        selector=new Spinner(this);
        selector.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Atheros AR9271 / USB","Wi-Fi interno / Android"}));root.addView(selector);
        reconnect=new Switch(this);reconnect.setText("Reinicializar al reconectar (en primer plano)");root.addView(reconnect);
        button(root,"Detectar interfaces",()->{refresh();log("Inventario actualizado");});
        button(root,"Inicializar / diagnosticar monitor",()->{
            if(selector.getSelectedItemPosition()==1){log("MediaTek: Android Wi-Fi API disponible="+(wifi!=null));log("BLOCKED monitor interno: Netlink denegado en pruebas previas; sin interfaz monitor autorizada");}
            else {UsbDevice d=find();if(d==null){log("WAIT conecte TP-Link v1");reconnect.setChecked(true);}else authorize(d);}
        });
        button(root,"Puntos de acceso (escaneo Android)",this::scan);
        button(root,"Compartir diagnóstico",()->{
            Intent share=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,output.getText().toString());startActivity(Intent.createChooser(share,"Exportar diagnóstico"));
        });
        button(root,"Limpiar consola",()->output.setText(""));
        ScrollView scroll=new ScrollView(this);output=new TextView(this);output.setTextSize(13);output.setTextIsSelectable(true);output.setTextColor(Color.rgb(140,230,190));scroll.addView(output);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        registerReceiver(receiver,new IntentFilter(PERMISSION),Context.RECEIVER_NOT_EXPORTED);
        IntentFilter topology=new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);topology.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);registerReceiver(receiver,topology,Context.RECEIVER_NOT_EXPORTED);
        log("Android 0.1 — diagnóstico experimental; monitor no implementado");
    }
    private void button(LinearLayout root,String text,Runnable action){Button b=new Button(this);b.setText(text);b.setOnClickListener(v->action.run());root.addView(b);}
    private void log(String message){runOnUiThread(()->{
        String line=Instant.now()+" "+message+"\n";output.append(line);
        if(output.length()>40000)output.setText(output.getText().subSequence(output.length()-30000,output.length()));
        try(FileOutputStream f=openFileOutput("uwb.log",MODE_APPEND)){f.write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        catch(IOException e){android.util.Log.e("UWB","log write failed",e);}
    });}
    private UsbDevice find(){if(usb==null)return null;for(UsbDevice d:usb.getDeviceList().values())if(Ar9271.matches(d))return d;return null;}
    private void refresh(){
        UsbDevice d=find();int id=d==null?-1:d.getDeviceId();
        inventory.setText("Wi-Fi interno: "+(wifi!=null?"API presente":"no disponible")+"\nAR9271: "+(d==null?"desconectado":d.getDeviceName()+" / 0CF3:9271"));
        if(id!=lastId){lastId=id;log(d==null?"USB desconectado":"USB detectado "+d.getDeviceName());if(d!=null&&reconnect.isChecked()&&!busy)authorize(d);}
    }
    private void authorize(UsbDevice d){
        if(busy||requesting)return;
        if(usb.hasPermission(d)){start(d);return;}
        requesting=true;
        try{usb.requestPermission(d,PendingIntent.getBroadcast(this,0,new Intent(PERMISSION).setPackage(getPackageName()),PendingIntent.FLAG_IMMUTABLE));log("WAIT autorización USB");}
        catch(RuntimeException e){requesting=false;log("ERROR permission: "+e);}
    }
    private void start(UsbDevice d){
        if(busy)return;busy=true;
        worker.execute(()->{
            try(InputStream in=getAssets().open("htc_9271-1.4.0.fw")){Ar9271.boot(usb,d,in.readAllBytes(),this::log);}
            catch(Exception e){log("ERROR "+e.getClass().getSimpleName()+": "+e.getMessage());}
            finally{runOnUiThread(()->busy=false);}
        });
    }
    private void scan(){
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION},1);log("Conceda ubicación precisa y vuelva a consultar");return;
        }
        try{
            if(wifi==null){log("Wi-Fi API no disponible");return;}
            var results=wifi.getScanResults();
            log("Android: "+results.size()+" resultados del último escaneo; no captura monitor");
            for(var r:results)output.append(r.getWifiSsid()+" | "+r.BSSID+" | "+r.frequency+" MHz | "+r.level+" dBm | "+r.capabilities+"\n");
        }catch(SecurityException e){log("BLOCKED Android scan: "+e.getMessage());}
    }
    @Override protected void onStart(){super.onStart();active=true;handler.post(poll);}
    @Override protected void onStop(){active=false;handler.removeCallbacks(poll);super.onStop();}
    @Override protected void onDestroy(){unregisterReceiver(receiver);worker.shutdown();super.onDestroy();}
}
