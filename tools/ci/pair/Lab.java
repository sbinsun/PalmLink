package dev.palmlink.lab;

import android.app.*;
import android.content.Intent;
import android.net.VpnService;
import android.os.*;
import android.util.Log;
import android.widget.TextView;
import java.io.*;
import java.net.*;

// Private to the two ephemeral Android emulators in CI. Never packaged with PalmLink.
public final class Lab extends Activity {
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!"ranchu".equals(Build.HARDWARE)) { finish(); return; }
        TextView screen = new TextView(this);
        screen.setText("PalmLink emulator fixture");
        setContentView(screen);
        Intent consent = VpnService.prepare(this);
        if (consent == null) start();
        else startActivityForResult(consent, 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK) start();
    }

    private void start() {
        startForegroundService(new Intent(this, Pair.class)
            .putExtra("host", getIntent().getBooleanExtra("host", false)));
    }

    public static final class Pair extends VpnService {
        private volatile ParcelFileDescriptor tun;
        private volatile Socket link;
        private volatile ServerSocket server;

        @Override public int onStartCommand(Intent intent, int flags, int id) {
            if (intent == null || !"ranchu".equals(Build.HARDWARE)) return START_NOT_STICKY;
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("test", "Emulator test", NotificationManager.IMPORTANCE_LOW));
            startForeground(1, new Notification.Builder(this,"test").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("PalmLink emulator test network").build());
            new Thread(() -> runPair(intent.getBooleanExtra("host", false))).start();
            return START_NOT_STICKY;
        }

        private static boolean endpoint(byte[] packet, int offset, int id) {
            return packet[offset] == 100 && packet[offset+1] == 64 &&
                packet[offset+2] == 0 && packet[offset+3] == id;
        }

        private static boolean valid(byte[] packet, int length, int src, int dst) {
            return length >= 20 && packet[0] == 0x45 && (packet[9] == 6 || packet[9] == 17) &&
                endpoint(packet,12,src) && endpoint(packet,16,dst);
        }

        private void runPair(boolean host) {
            int me = host ? 1 : 2, peer = 3 - me;
            try {
                InetAddress localhost = InetAddress.getByName("127.0.0.1");
                if (host) {
                    server = new ServerSocket(42316,1,localhost);
                    server.setSoTimeout(90000);
                    Log.i("PalmLab", "Listening");
                    link = server.accept();
                    server.close();
                } else link = new Socket(localhost,42316);
                link.setTcpNoDelay(true);
                tun = new Builder().setSession("PalmLink CI").setBlocking(true).setMtu(1400)
                    .addAllowedApplication("com.palmlink.app")
                    .addAddress("100.64.0."+me,32).addRoute("100.64.0."+peer,32).establish();
                if (tun == null) throw new IOException("VPN permission unavailable");
                FileInputStream fromApp = new FileInputStream(tun.getFileDescriptor());
                FileOutputStream toApp = new FileOutputStream(tun.getFileDescriptor());
                DataInputStream fromPeer = new DataInputStream(link.getInputStream());
                DataOutputStream toPeer = new DataOutputStream(new BufferedOutputStream(link.getOutputStream()));
                new Thread(() -> {
                    try {
                        byte[] data = new byte[1500];
                        int n;
                        boolean stun = false, dtls = false, media = false;
                        while ((n = fromApp.read(data)) > 0) {
                            if (!valid(data,n,me,peer)) continue;
                            // Report only packet classes on the test TUN, never payload bytes.
                            if (data[9] == 17 && n >= 40) {
                                int type = data[28] & 255;
                                if (!stun && n >= 48 && type < 4 && data[32] == 0x21 &&
                                        data[33] == 0x12 && data[34] == (byte) 0xa4 && data[35] == 0x42) {
                                    stun = true;
                                    Log.i("PalmLab", "STUN on tunnel");
                                } else if (!dtls && type >= 20 && type <= 23) {
                                    dtls = true;
                                    Log.i("PalmLab", "DTLS on tunnel");
                                } else if (!media && type >= 128 && type < 192 && n > 200) {
                                    media = true;
                                    Log.i("PalmLab", "Media on tunnel");
                                }
                            }
                            toPeer.writeShort(n);
                            toPeer.write(data,0,n);
                            toPeer.flush();
                        }
                    } catch (IOException e) { Log.i("PalmLab","Output closed"); }
                    finally { stopSelf(); }
                }).start();
                Log.i("PalmLab", "Ready");
                byte[] data = new byte[1500];
                while (true) {
                    int n = fromPeer.readUnsignedShort();
                    if (n > data.length) throw new IOException("Oversize");
                    fromPeer.readFully(data,0,n);
                    if (valid(data,n,peer,me)) toApp.write(data,0,n);
                }
            } catch (Exception e) { Log.e("PalmLab","Fixture ended",e); }
            finally { stopSelf(); }
        }

        @Override public void onDestroy() {
            for (Closeable resource : new Closeable[]{server,link,tun}) {
                try { if (resource != null) resource.close(); } catch (IOException ignored) {}
            }
            super.onDestroy();
        }
    }
}
