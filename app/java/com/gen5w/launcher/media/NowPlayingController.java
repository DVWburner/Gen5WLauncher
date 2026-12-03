package com.gen5w.launcher.media;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import com.gen5w.launcher.action.AppLauncher;
import com.gen5w.launcher.ipc.NowPlayingNormalizer;
import com.gen5w.launcher.ipc.SwitcherClient;
import com.gen5w.launcher.model.ActionSpec;
import com.gen5w.launcher.render.AssetResolver;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Listens for Hyundai/Kia Gen5W OEM AV widget broadcasts (CarPlay, Android Auto, Bluetooth,
 * FM/AM/DAB Radio, SiriusXM, USB Music, Sounds of Nature, Streaming) plus standard Android
 * media broadcasts, decodes album artwork off the UI thread, and dispatches media transport
 * commands (Play/Pause, Next, Previous, Open Active Player) across OEM remote services,
 * Broadcom AVRCP, AudioManager, and root InputManager key injection.
 */
public final class NowPlayingController {
    public interface Listener {
        void onNowPlayingUpdated(NowPlayingNormalizer.State state, Bitmap albumArt);
    }

    private static final int ART_MAX_DIM_PX = 320;
    private static final int MAX_URI_ART_BYTES = 4 * 1024 * 1024;

    // Verified from Launcher_WP3 Q/ae/aq/ay/bn onClick: 1 = NEXT, 2 = PREV, 3 = PLAY_PAUSE
    private static final int REMOTE_CMD_NEXT = 1;
    private static final int REMOTE_CMD_PREV = 2;
    private static final int REMOTE_CMD_PLAY_PAUSE = 3;

    // Verified from Launcher_WP3 Y/aH (Radio/SXM): 1 = tuneUp/next, 2 = tuneDown/prev
    private static final int RADIO_CMD_NEXT = 1;
    private static final int RADIO_CMD_PREV = 2;

    // Verified from Launcher_WP3 n (BTAudioView): 4 = PLAY, 5 = PAUSE, 7 = NEXT, 8 = PREV
    private static final int BT_CMD_PLAY = 4;
    private static final int BT_CMD_PAUSE = 5;
    private static final int BT_CMD_NEXT = 7;
    private static final int BT_CMD_PREV = 8;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService artDecodeExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "gen5w-album-art");
            t.setDaemon(true);
            return t;
        }
    });

    private final Map<String, RemoteMediaSlot> remoteSlots = new HashMap<String, RemoteMediaSlot>();
    private Listener listener;
    private boolean receiverRegistered = false;
    private NowPlayingNormalizer.State currentState = NowPlayingNormalizer.State.IDLE;
    private Bitmap currentAlbumArt = null;
    private int lastArtworkHash = 0;
    private int lastArtworkLen = 0;
    private String lastArtworkUri = "";
    private int artworkDecodeSeq = 0;

    private Object btAvrcpProxy = null;
    private boolean btAvrcpRequested = false;

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            handleBroadcastIntent(intent);
        }
    };

    private static final class RemoteMediaSlot implements ServiceConnection {
        final String action;
        final String stubClassName;
        IBinder binder;
        Object ifaceProxy;
        Method sendCmdMethod;
        boolean bound;
        Integer pendingCmd;

        RemoteMediaSlot(String action, String stubClassName) {
            this.action = action;
            this.stubClassName = stubClassName;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            this.binder = service;
            this.ifaceProxy = null;
            this.sendCmdMethod = null;
            if (service != null) {
                try {
                    Class<?> stubCls = Class.forName(stubClassName);
                    Method asIface = stubCls.getMethod("asInterface", IBinder.class);
                    Object proxy = asIface.invoke(null, service);
                    if (proxy != null) {
                        Method m = proxy.getClass().getMethod("sendCommand", int.class, int.class);
                        this.ifaceProxy = proxy;
                        this.sendCmdMethod = m;
                    }
                } catch (Throwable ignored) {
                }
            }
            Integer queued = this.pendingCmd;
            this.pendingCmd = null;
            if (queued != null) {
                invokeSendCommand(queued.intValue());
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            this.binder = null;
            this.ifaceProxy = null;
            this.sendCmdMethod = null;
        }

        boolean invokeSendCommand(int cmd) {
            if (ifaceProxy != null && sendCmdMethod != null && binder != null && binder.isBinderAlive()) {
                try {
                    sendCmdMethod.invoke(ifaceProxy, Integer.valueOf(cmd), Integer.valueOf(0));
                    return true;
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
    }

    public NowPlayingController(Context context) {
        this.appContext = context.getApplicationContext();
        initRemoteSlots();
    }

    private void initRemoteSlots() {
        remoteSlots.put("carplay", new RemoteMediaSlot(
                "android.intent.action.REMOTE_CARPLAY_SERVICE",
                "com.hkmc.remote.media.IRemoteCarPlayService$Stub"));
        remoteSlots.put("android_auto", new RemoteMediaSlot(
                "android.intent.action.REMOTE_ANDROID_AUTO_SERVICE",
                "com.hkmc.remote.media.IRemoteAndroidAutoService$Stub"));
        remoteSlots.put("usb_music", new RemoteMediaSlot(
                "android.intent.action.REMOTE_MUSIC_SERVICE",
                "com.hkmc.remote.media.IRemoteMusicService$Stub"));
        remoteSlots.put("nature_sound", new RemoteMediaSlot(
                "android.intent.action.REMOTE_NATURE_SOUND_SERVICE",
                "com.hkmc.remote.media.IRemoteNatureSoundService$Stub"));
        remoteSlots.put("carlife", new RemoteMediaSlot(
                "android.intent.action.REMOTE_CARLIFE_SERVICE",
                "com.hkmc.remote.media.IRemoteCarLifeService$Stub"));
        remoteSlots.put("radio", new RemoteMediaSlot(
                "android.intent.action.REMOTE_RADIO_SERVICE",
                "com.hkmc.remote.media.IRemoteRadioService$Stub"));
        remoteSlots.put("sxm", remoteSlots.get("radio"));
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public NowPlayingNormalizer.State getState() {
        return currentState;
    }

    public Bitmap getAlbumArt() {
        return currentAlbumArt;
    }

    public Map<String, String> buildTelemetryOverlay() {
        return currentState.toTelemetryMap(SystemClock.elapsedRealtime());
    }

    public void start() {
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter();
            for (String act : NowPlayingNormalizer.ALL_MEDIA_BROADCAST_ACTIONS) {
                filter.addAction(act);
            }
            try {
                appContext.registerReceiver(mediaReceiver, filter);
                receiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
        requestWidgetUpdate();
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (receiverRegistered && "none".equals(currentState.sourceId)) {
                    requestWidgetUpdate();
                }
            }
        }, 700L);
    }

    public void requestWidgetUpdate() {
        try {
            Intent req = new Intent("com.hkmc.request.widgetupdate");
            appContext.sendBroadcast(req);
        } catch (Throwable ignored) {
        }
    }

    public void release() {
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(mediaReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
        for (RemoteMediaSlot slot : remoteSlots.values()) {
            if (slot != null && slot.bound) {
                try {
                    appContext.unbindService(slot);
                } catch (Throwable ignored) {
                }
                slot.bound = false;
                slot.binder = null;
                slot.ifaceProxy = null;
            }
        }
        artDecodeExecutor.shutdownNow();
    }

    private void handleBroadcastIntent(Intent intent) {
        String action = intent.getAction();
        if (action == null || action.isEmpty()) {
            return;
        }
        Map<String, Object> extrasMap = extractBundleMap(intent.getExtras());
        NowPlayingNormalizer.State next = NowPlayingNormalizer.applyBroadcast(
                currentState, action, extrasMap, SystemClock.elapsedRealtime());
        currentState = next;

        if ("bt_audio".equals(next.sourceId)) {
            ensureBtAvrcpProxy();
        } else if (remoteSlots.containsKey(next.sourceId)) {
            ensureRemoteSlotBound(remoteSlots.get(next.sourceId));
        }

        if (next.artworkChanged) {
            scheduleArtworkUpdate(next.artworkRawBytes, next.artworkUri, next.hasArtwork);
        } else {
            notifyListener();
        }
    }

    private static Map<String, Object> extractBundleMap(Bundle extras) {
        if (extras == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        try {
            for (String k : extras.keySet()) {
                out.put(k, extras.get(k));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private void scheduleArtworkUpdate(final byte[] rawBytes, final String artUri, boolean hasArtFlag) {
        if (!hasArtFlag || (rawBytes == null && (artUri == null || artUri.isEmpty()))) {
            lastArtworkHash = 0;
            lastArtworkLen = 0;
            lastArtworkUri = "";
            artworkDecodeSeq++;
            currentAlbumArt = null;
            notifyListener();
            return;
        }

        if (rawBytes != null && rawBytes.length > 0) {
            final int hash = Arrays.hashCode(rawBytes);
            final int len = rawBytes.length;
            if (currentAlbumArt != null && hash == lastArtworkHash && len == lastArtworkLen) {
                notifyListener();
                return;
            }
            lastArtworkHash = hash;
            lastArtworkLen = len;
            lastArtworkUri = "";
            final int seq = ++artworkDecodeSeq;
            notifyListener();
            artDecodeExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final Bitmap decoded = AssetResolver.decodeBitmapBounded(rawBytes, ART_MAX_DIM_PX, ART_MAX_DIM_PX);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != artworkDecodeSeq) {
                                return;
                            }
                            currentAlbumArt = decoded;
                            if (decoded == null) {
                                NowPlayingNormalizer.State copy = currentState.copy();
                                copy.hasArtwork = false;
                                currentState = copy;
                            }
                            notifyListener();
                        }
                    });
                }
            });
            return;
        }

        if (artUri != null && !artUri.isEmpty()) {
            if (currentAlbumArt != null && artUri.equals(lastArtworkUri)) {
                notifyListener();
                return;
            }
            lastArtworkUri = artUri;
            lastArtworkHash = 0;
            lastArtworkLen = 0;
            final int seq = ++artworkDecodeSeq;
            notifyListener();
            artDecodeExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final Bitmap decoded = decodeUriBitmapSafe(artUri);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != artworkDecodeSeq) {
                                return;
                            }
                            currentAlbumArt = decoded;
                            if (decoded == null) {
                                NowPlayingNormalizer.State copy = currentState.copy();
                                copy.hasArtwork = false;
                                currentState = copy;
                            }
                            notifyListener();
                        }
                    });
                }
            });
        }
    }

    private Bitmap decodeUriBitmapSafe(String uriStr) {
        InputStream in = null;
        try {
            Uri uri = uriStr.startsWith("/") ? Uri.parse("file://" + uriStr) : Uri.parse(uriStr);
            in = appContext.getContentResolver().openInputStream(uri);
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_URI_ART_BYTES) {
                    return null;
                }
                bos.write(buf, 0, n);
            }
            return AssetResolver.decodeBitmapBounded(bos.toByteArray(), ART_MAX_DIM_PX, ART_MAX_DIM_PX);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onNowPlayingUpdated(currentState, currentAlbumArt);
        }
    }

    public static boolean isMediaCommand(String cmd) {
        if (cmd == null) return false;
        String low = cmd.trim().toLowerCase(Locale.US);
        return "media_play_pause".equals(low)
                || "media_next".equals(low)
                || "media_prev".equals(low)
                || "media_previous".equals(low)
                || "media_open".equals(low);
    }

    public boolean dispatchMediaCommand(Context activityContext, String rawCmd) {
        if (rawCmd == null) {
            return false;
        }
        String cmd = rawCmd.trim().toLowerCase(Locale.US);
        if ("media_open".equals(cmd)) {
            return openActiveMediaApp(activityContext != null ? activityContext : appContext);
        }
        boolean isNext = "media_next".equals(cmd);
        boolean isPrev = "media_prev".equals(cmd) || "media_previous".equals(cmd);
        boolean isPlayPause = "media_play_pause".equals(cmd);
        if (!isNext && !isPrev && !isPlayPause) {
            return false;
        }

        String src = currentState.sourceId;
        boolean handledByOem = false;

        if ("radio".equals(src) || "sxm".equals(src)) {
            if (isPlayPause) {
                SwitcherClient.sendCarCommandAsync("volume_mute_toggle", "", null);
                handledByOem = true;
            } else {
                int rCmd = isNext ? RADIO_CMD_NEXT : RADIO_CMD_PREV;
                handledByOem = sendRemoteSlotCommand(remoteSlots.get("radio"), rCmd);
            }
        } else if ("bt_audio".equals(src)) {
            int btCmd = isNext ? BT_CMD_NEXT
                    : (isPrev ? BT_CMD_PREV : (currentState.playing ? BT_CMD_PAUSE : BT_CMD_PLAY));
            handledByOem = sendBtAvrcpCommand(btCmd);
        } else if (remoteSlots.containsKey(src)) {
            int mCmd = isNext ? REMOTE_CMD_NEXT : (isPrev ? REMOTE_CMD_PREV : REMOTE_CMD_PLAY_PAUSE);
            handledByOem = sendRemoteSlotCommand(remoteSlots.get(src), mCmd);
        }

        if (!handledByOem) {
            int keyCode = isNext ? KeyEvent.KEYCODE_MEDIA_NEXT
                    : (isPrev ? KeyEvent.KEYCODE_MEDIA_PREVIOUS : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            dispatchAudioManagerMediaKey(keyCode);
            String svcCmd = isNext ? "media_next" : (isPrev ? "media_prev" : "media_play_pause");
            SwitcherClient.sendCarCommandAsync(svcCmd, "", null);
        }

        if (isPlayPause && currentState.hasActiveMedia()) {
            NowPlayingNormalizer.State optimistic = currentState.copy();
            optimistic.playing = !currentState.playing;
            optimistic.lastTimeSampleAtMs = SystemClock.elapsedRealtime();
            currentState = optimistic;
            notifyListener();
        }

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                requestWidgetUpdate();
            }
        }, 250L);
        return true;
    }

    public boolean openActiveMediaApp(Context ctx) {
        String src = currentState.sourceId;
        if ("carplay".equals(src)) {
            return AppLauncher.launchPreset(ctx, "carplay");
        }
        if ("android_auto".equals(src)) {
            return AppLauncher.launchPreset(ctx, "android_auto");
        }
        if ("bt_audio".equals(src)) {
            return AppLauncher.launchPreset(ctx, "bt_audio");
        }
        if ("radio".equals(src)) {
            return AppLauncher.launchPreset(ctx, "radio");
        }
        if ("sxm".equals(src)) {
            return AppLauncher.launchPreset(ctx, "sxm");
        }
        if ("usb_music".equals(src)) {
            return AppLauncher.launchPreset(ctx, "usb_music");
        }
        if ("nature_sound".equals(src)) {
            return AppLauncher.launchPreset(ctx, "nature_sound");
        }
        if ("carlife".equals(src)) {
            return AppLauncher.launchPreset(ctx, "carlife");
        }
        if ("streaming".equals(src)) {
            return AppLauncher.launchPreset(ctx, "global_mode_bc");
        }
        if ("third_party".equals(src) && !currentState.activePackage.isEmpty()) {
            ActionSpec spec = new ActionSpec();
            spec.type = "launch";
            spec.pkg = currentState.activePackage;
            if (AppLauncher.launchAction(ctx, spec)) {
                return true;
            }
        }
        return AppLauncher.launchPreset(ctx, "mediagate");
    }

    private void dispatchAudioManagerMediaKey(int keyCode) {
        try {
            AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0);
            am.dispatchMediaKeyEvent(down);
            am.dispatchMediaKeyEvent(up);
        } catch (Throwable ignored) {
        }
    }

    private boolean ensureRemoteSlotBound(RemoteMediaSlot slot) {
        if (slot == null) {
            return false;
        }
        if (slot.ifaceProxy != null && slot.binder != null && slot.binder.isBinderAlive()) {
            return true;
        }
        try {
            Intent bindIntent = new Intent(slot.action);
            PackageManager pm = appContext.getPackageManager();
            List<ResolveInfo> matches = pm.queryIntentServices(bindIntent, 0);
            if (matches != null && !matches.isEmpty() && matches.get(0).serviceInfo != null) {
                bindIntent.setComponent(new ComponentName(
                        matches.get(0).serviceInfo.packageName,
                        matches.get(0).serviceInfo.name));
            }
            boolean ok = appContext.bindService(bindIntent, slot, Context.BIND_AUTO_CREATE);
            if (ok) {
                slot.bound = true;
            }
            return ok;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean sendRemoteSlotCommand(RemoteMediaSlot slot, int cmd) {
        if (slot == null) {
            return false;
        }
        if (slot.invokeSendCommand(cmd)) {
            return true;
        }
        slot.pendingCmd = Integer.valueOf(cmd);
        return ensureRemoteSlotBound(slot);
    }

    private void ensureBtAvrcpProxy() {
        if (btAvrcpProxy != null || btAvrcpRequested) {
            return;
        }
        btAvrcpRequested = true;
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                return;
            }
            int avrcpProfileId = resolveAvrcpControllerProfileId();
            if (avrcpProfileId < 0) {
                return;
            }
            adapter.getProfileProxy(appContext, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    btAvrcpProxy = proxy;
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    btAvrcpProxy = null;
                    btAvrcpRequested = false;
                }
            }, avrcpProfileId);
        } catch (Throwable ignored) {
        }
    }

    private static int resolveAvrcpControllerProfileId() {
        String[] fieldNames = new String[] { "AVRCP_CONTROLLER", "AVRCP_CT" };
        for (String fn : fieldNames) {
            try {
                Field f = BluetoothProfile.class.getField(fn);
                return f.getInt(null);
            } catch (Throwable ignored) {
            }
        }
        // Broadcom / AOSP KitKat AVRCP_CONTROLLER constant fallback
        return 11;
    }

    private boolean sendBtAvrcpCommand(int btCmd) {
        ensureBtAvrcpProxy();
        Object proxy = btAvrcpProxy;
        if (proxy == null) {
            return false;
        }
        try {
            Method m = proxy.getClass().getMethod("sendBTAudioCommand", int.class, int.class);
            m.invoke(proxy, Integer.valueOf(btCmd), Integer.valueOf(0));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
