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
import android.os.Parcel;
import android.os.SystemClock;
import android.view.KeyEvent;

import com.gen5w.launcher.action.AppLauncher;
import com.gen5w.launcher.ipc.NowPlayingNormalizer;
import com.gen5w.launcher.ipc.RadioAudio;
import com.gen5w.launcher.ipc.RadioLevel;
import com.gen5w.launcher.ipc.SwitcherClient;
import com.gen5w.launcher.ipc.UserMute;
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
    private static final long REMOTE_BIND_TIMEOUT_MS = 700L;
    private static final long REMOTE_BIND_COOLDOWN_MS = 10_000L;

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
    private final ExecutorService remoteCmdExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "gen5w-media-cmd");
            t.setDaemon(true);
            return t;
        }
    });

    private final Map<String, RemoteMediaSlot> remoteSlots = new HashMap<String, RemoteMediaSlot>();
    private final RadioArtwork radioArtwork;
    private Listener listener;
    private boolean receiverRegistered = false;
    private volatile NowPlayingNormalizer.State currentState = NowPlayingNormalizer.State.IDLE;
    private Bitmap currentAlbumArt = null;
    private int lastArtworkHash = 0;
    private int lastArtworkLen = 0;
    private String lastArtworkUri = "";
    private final MediaSelection selection = new MediaSelection();
    private final Runnable expireEarlyPacket = () -> selection.expireEarlyPacket(SystemClock.elapsedRealtime());
    private final Runnable refreshSource = () -> {
        if (!this.released && this.receiverRegistered) requestWidgetUpdate();
    };

    private int artworkDecodeSeq = 0;

    private final Gen5wBluetooth btTransport;
    private volatile int btEpoch;
    private volatile boolean released;
    private volatile Object btAvrcpProxy;
    private volatile boolean btAvrcpRequested;
    private volatile int btRequestGeneration;
    private long btRetryAt;
    private volatile int btProfileId = -1;

    private final ExecutorService muteExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "gen5w-radio-mute");
            t.setDaemon(true);
            return t;
        }
    });
    private volatile int muteEpoch;
    private boolean mutePending;
    private SwitcherClient.SimpleCallback muteFeedback;
    private String muteInfo = "";

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            handleBroadcastIntent(intent);
        }
    };

    private final class RemoteMediaSlot implements ServiceConnection {
        final String action;
        final String stubClassName;
        final String interfaceDescriptor;
        final String packageHint;
        volatile IBinder binder;
        volatile Object ifaceProxy;
        volatile Method sendCmdMethod;
        volatile boolean bound;
        volatile boolean binding;
        volatile int bindSeq;
        volatile long bindStartedAtMs;
        volatile long bindFailedUntilMs;
        volatile Runnable bindTimeoutRunnable;
        volatile Integer pendingCmd;
        volatile int pendingFallbackKeyCode;
        volatile String pendingFallbackSvcCmd;

        RemoteMediaSlot(String action, String stubClassName, String packageHint) {
            this.action = action;
            this.stubClassName = stubClassName;
            this.interfaceDescriptor = stubClassName.endsWith("$Stub")
                    ? stubClassName.substring(0, stubClassName.length() - 5)
                    : stubClassName;
            this.packageHint = packageHint;
        }

        void cancelBindTimeout() {
            Runnable r = this.bindTimeoutRunnable;
            this.bindTimeoutRunnable = null;
            if (r != null) {
                mainHandler.removeCallbacks(r);
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            cancelBindTimeout();
            this.bindSeq++;
            this.binding = false;
            this.bindStartedAtMs = 0L;
            this.bindFailedUntilMs = 0L;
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
                    // Fallback to direct raw Binder Parcel transaction 1 (sendCommand(int, int))
                }
            }
            Integer queued = this.pendingCmd;
            int fbKey = this.pendingFallbackKeyCode;
            String fbSvc = this.pendingFallbackSvcCmd;
            this.pendingCmd = null;
            this.pendingFallbackKeyCode = 0;
            this.pendingFallbackSvcCmd = null;
            if (queued != null) {
                if (service == null || !dispatchAsync(queued.intValue(), fbKey, fbSvc)) {
                    dispatchFallbackMediaCommand(fbKey, fbSvc);
                }
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            cancelBindTimeout();
            this.bindSeq++;
            this.binding = false;
            this.bindStartedAtMs = 0L;
            this.binder = null;
            this.ifaceProxy = null;
            this.sendCmdMethod = null;
        }

        boolean isConnected() {
            IBinder b = this.binder;
            return b != null && b.isBinderAlive();
        }

        boolean dispatchAsync(final int cmd, final int fallbackKeyCode, final String fallbackSvcCmd) {
            final IBinder b = this.binder;
            if (b == null || !b.isBinderAlive()) {
                this.binder = null;
                this.ifaceProxy = null;
                this.sendCmdMethod = null;
                return false;
            }
            final Object proxy = this.ifaceProxy;
            final Method method = this.sendCmdMethod;
            try {
                remoteCmdExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (invokeSendCommandSync(b, proxy, method, cmd)) {
                            return;
                        }
                        if (!b.isBinderAlive()) {
                            binder = null;
                            ifaceProxy = null;
                            sendCmdMethod = null;
                        }
                        dispatchFallbackMediaCommand(fallbackKeyCode, fallbackSvcCmd);
                    }
                });
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private boolean invokeSendCommandSync(IBinder b, Object proxy, Method method, int cmd) {
            if (proxy != null && method != null) {
                try {
                    method.invoke(proxy, Integer.valueOf(cmd), Integer.valueOf(0));
                    return true;
                } catch (Throwable ignored) {
                }
            }
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(interfaceDescriptor);
                data.writeInt(cmd);
                data.writeInt(0);
                boolean ok = b.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0);
                reply.readException();
                return ok;
            } catch (Throwable ignored) {
                return false;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
    }

    public NowPlayingController(Context context) {
        this.appContext = context.getApplicationContext();
        radioArtwork = new RadioArtwork(appContext, new RadioArtwork.Output() {
            @Override
            public void display(Bitmap bitmap, String key, String origin) {
                if (bitmap == null) {
                    return;
                }
                currentAlbumArt = bitmap;
                NowPlayingNormalizer.State copy = currentState.copy();
                copy.hasArtwork = true;
                currentState = copy;
                notifyListener();
            }
        });
        initRemoteSlots();
        btTransport = new Gen5wBluetooth(appContext, mainHandler);
    }

    private void initRemoteSlots() {
        remoteSlots.put("carplay", new RemoteMediaSlot(
                "android.intent.action.REMOTE_CARPLAY_SERVICE",
                "com.hkmc.remote.media.IRemoteCarPlayService$Stub",
                "com.daudio.app.dipo"));
        remoteSlots.put("android_auto", new RemoteMediaSlot(
                "android.intent.action.REMOTE_ANDROID_AUTO_SERVICE",
                "com.hkmc.remote.media.IRemoteAndroidAutoService$Stub",
                null));
        remoteSlots.put("usb_music", new RemoteMediaSlot(
                "android.intent.action.REMOTE_MUSIC_SERVICE",
                "com.hkmc.remote.media.IRemoteMusicService$Stub",
                null));
        remoteSlots.put("nature_sound", new RemoteMediaSlot(
                "android.intent.action.REMOTE_NATURE_SOUND_SERVICE",
                "com.hkmc.remote.media.IRemoteNatureSoundService$Stub",
                null));
        remoteSlots.put("carlife", new RemoteMediaSlot(
                "android.intent.action.REMOTE_CARLIFE_SERVICE",
                "com.hkmc.remote.media.IRemoteCarLifeService$Stub",
                null));
        remoteSlots.put("radio", new RemoteMediaSlot(
                "android.intent.action.REMOTE_RADIO_SERVICE",
                "com.hkmc.remote.media.IRemoteRadioService$Stub",
                null));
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
        NowPlayingNormalizer.State state = currentState;
        Map<String, String> view = state.toTelemetryMap(SystemClock.elapsedRealtime());
        if (RadioAudio.held(state.sourceId)) {
            view.put("audio.muted", "1");
        }
        return view;
    }

    public void start() {
        try {
            muteExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    if (!released) {
                        RadioAudio.prepare(appContext);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter();
            for (String act : NowPlayingNormalizer.ALL_MEDIA_BROADCAST_ACTIONS) {
                filter.addAction(act);
            }
            for (String signal : MediaSelection.SIGNALS) filter.addAction(signal);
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
        released = true;
        mainHandler.removeCallbacks(refreshSource);
        mainHandler.removeCallbacks(expireEarlyPacket);
        muteFeedback = null;
        muteExecutor.shutdownNow();
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(mediaReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
        leaveBluetooth();
        for (RemoteMediaSlot slot : remoteSlots.values()) {
            if (slot != null) {
                slot.cancelBindTimeout();
                slot.bindSeq++;
                slot.pendingCmd = null;
                slot.pendingFallbackKeyCode = 0;
                slot.pendingFallbackSvcCmd = null;
                slot.binding = false;
                slot.bindStartedAtMs = 0L;
                slot.bindFailedUntilMs = 0L;
                if (slot.bound) {
                    try {
                        appContext.unbindService(slot);
                    } catch (Throwable ignored) {
                    }
                    slot.bound = false;
                }
                slot.binder = null;
                slot.ifaceProxy = null;
                slot.sendCmdMethod = null;
            }
        }
        ++artworkDecodeSeq;
        radioArtwork.release();
        artDecodeExecutor.shutdownNow();
        remoteCmdExecutor.shutdownNow();
    }

    private void handleBroadcastIntent(Intent intent) {
        String action = intent.getAction();
        if (action == null || action.isEmpty()) {
            return;
        }
        Map<String, Object> extrasMap = extractBundleMap(intent.getExtras());
        NowPlayingNormalizer.State prev = currentState;
        boolean wasBluetooth = "bt_audio".equals(prev.sourceId);
        NowPlayingNormalizer.State next = selection.accept(prev, action, extrasMap, SystemClock.elapsedRealtime());
        if (selection.receivedEarlyPacket()) {
            mainHandler.removeCallbacks(expireEarlyPacket);
            mainHandler.postDelayed(expireEarlyPacket, 1200L);
        }
        if (next == null) return;
        action = selection.packetAction(action);
        extrasMap = selection.packetData(extrasMap);
        if (selection.needsRefresh()) {
            mainHandler.removeCallbacks(refreshSource);
            mainHandler.postDelayed(refreshSource, 300L);
        }
        boolean sourceChanged = !prev.sourceId.equals(next.sourceId)
                || !prev.sourceLabel.equals(next.sourceLabel);
        if (sourceChanged) {
            muteEpoch++;
            RadioAudio.forget();
            radioArtwork.stop();
            resetArtwork();
        }
        currentState = next;

        if (wasBluetooth && !"bt_audio".equals(next.sourceId)) {
            leaveBluetooth();
        }
        if ("bt_audio".equals(next.sourceId)) {
            if (!wasBluetooth && !released && !btTransport.prepare()) {
                ensureBtAvrcpProxy();
            }
        } else if (remoteSlots.containsKey(next.sourceId)) {
            ensureRemoteSlotBound(remoteSlots.get(next.sourceId));
        }

        boolean sxm = "sxm".equals(next.sourceId);
        if (sxm || ("radio".equals(next.sourceId) && "FM Radio".equals(next.sourceLabel))) {
            if ("com.hkmc.radio.widgetupdate".equals(action) || "com.hkmc.sxmradio.widgetupdate".equals(action)) {
                if (radioArtwork.tune(sxm, extrasMap)) {
                    resetArtwork();
                }
            }
            NowPlayingNormalizer.State copy = next.copy();
            copy.hasArtwork = currentAlbumArt != null;
            currentState = copy;
            notifyListener();
            return;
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

    private void resetArtwork() {
        lastArtworkHash = 0;
        lastArtworkLen = 0;
        lastArtworkUri = "";
        artworkDecodeSeq++;
        currentAlbumArt = null;
    }

    private void scheduleArtworkUpdate(final byte[] rawBytes, final String artUri, boolean hasArtFlag) {
        if (!hasArtFlag || (rawBytes == null && (artUri == null || artUri.isEmpty()))) {
            resetArtwork();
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

    public void setMuteFeedback(SwitcherClient.SimpleCallback cb) {
        muteFeedback = cb;
    }

    private void muteFinished(boolean ok, String status) {
        mutePending = false;
        if (released) {
            return;
        }
        muteInfo = status;
        if (muteFeedback != null) {
            muteFeedback.onResult(ok, status);
        }
    }

    private void toggleRadio(final String source) {
        if (mutePending || released) {
            return;
        }
        final int epoch = muteEpoch;
        mutePending = true;
        muteInfo = "Reading user mute";
        SwitcherClient.sendCarCommandAsync("radio_user_mute", "", new SwitcherClient.SimpleCallback() {
            @Override
            public void onResult(boolean ok, final String status) {
                if (released) {
                    mutePending = false;
                    return;
                }
                // A missing interface is the only reply that guarantees no write was tried.
                // Never replay a command after a timeout, rejection or ambiguous result.
                if (!ok && status != null && status.startsWith(UserMute.NO_API)
                        && source.equals(currentState.sourceId)) {
                    try {
                        muteExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                boolean resultOk = false;
                                String resultText = "Mute failed";
                                boolean shouldNotify = false;
                                try {
                                    if (released) {
                                        return;
                                    }
                                    if (!source.equals(currentState.sourceId)) {
                                        resultOk = false;
                                        resultText = "Source changed";
                                        shouldNotify = true;
                                        return;
                                    }
                                    UserMute.Result result = RadioAudio.toggle(source, new RadioLevel.Guard() {
                                        @Override
                                        public boolean active() {
                                            return !released && muteEpoch == epoch
                                                    && source.equals(currentState.sourceId);
                                        }
                                    });
                                    resultOk = result.ok;
                                    resultText = result.text + (result.ok ? "" : "\nSvc " + status.substring(UserMute.NO_API.length()));
                                    shouldNotify = true;
                                } catch (Throwable t) {
                                    resultOk = false;
                                    resultText = "Mute " + t.getClass().getSimpleName();
                                    shouldNotify = true;
                                } finally {
                                    final boolean finalOk = resultOk;
                                    final String finalText = resultText;
                                    final boolean notify = shouldNotify;
                                    mainHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (notify) {
                                                muteFinished(finalOk, finalText);
                                            } else {
                                                mutePending = false;
                                            }
                                        }
                                    });
                                }
                            }
                        });
                    } catch (Throwable rejected) {
                        muteFinished(false, "Mute executor unavailable");
                    }
                } else {
                    muteFinished(ok, "Svc " + status);
                }
            }
        });
    }

    // Same AudioManager route as B2. Do not duplicate a key through HomeSwitcher.
    private void satelliteKey(int keyCode) {
        boolean sent = dispatchAudioManagerMediaKey(keyCode);
        String name = keyCode == KeyEvent.KEYCODE_MEDIA_NEXT ? "next" : "prev";
        radioArtwork.transport("AudioManager " + name + (sent ? " sent" : " failed"));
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
        int keyCode = isNext ? KeyEvent.KEYCODE_MEDIA_NEXT
                : (isPrev ? KeyEvent.KEYCODE_MEDIA_PREVIOUS : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        String svcCmd = isNext ? "media_next" : (isPrev ? "media_prev" : "media_play_pause");
        boolean handledByOem = false;

        if (UserMute.radio(src)) {
            if (isPlayPause) {
                toggleRadio(src);
                handledByOem = true;
            } else if ("sxm".equals(src)) {
                final int key = isNext ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                radioArtwork.stepSatellite(isNext, new Runnable() {
                    @Override
                    public void run() {
                        if ("sxm".equals(currentState.sourceId)) {
                            satelliteKey(key);
                        }
                    }
                });
                handledByOem = true;
            } else {
                int rCmd = isNext ? RADIO_CMD_NEXT : RADIO_CMD_PREV;
                handledByOem = sendRemoteSlotCommand(remoteSlots.get("radio"), rCmd, keyCode, svcCmd);
            }
        } else if ("bt_audio".equals(src)) {
            int btCmd = isNext ? BT_CMD_NEXT
                    : (isPrev ? BT_CMD_PREV : (currentState.playing ? BT_CMD_PAUSE : BT_CMD_PLAY));
            dispatchBluetooth(btCmd, svcCmd);
            handledByOem = true;
        } else if (remoteSlots.containsKey(src)) {
            int mCmd = isNext ? REMOTE_CMD_NEXT : (isPrev ? REMOTE_CMD_PREV : REMOTE_CMD_PLAY_PAUSE);
            handledByOem = sendRemoteSlotCommand(remoteSlots.get(src), mCmd, keyCode, svcCmd);
        }

        if (!handledByOem) {
            dispatchFallbackMediaCommand(keyCode, svcCmd);
        }

        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                requestWidgetUpdate();
            }
        }, 250L);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                requestWidgetUpdate();
            }
        }, 750L);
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

    public String satelliteDiagnostics() {
        String radio = radioArtwork.diagnostics();
        return muteInfo.isEmpty() ? radio : "Mute    " + muteInfo + "\n" + radio;
    }

    private boolean dispatchAudioManagerMediaKey(int keyCode) {
        try {
            AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return false;
            }
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0);
            am.dispatchMediaKeyEvent(down);
            // Once DOWN is accepted, a failed UP must not generate another play/pause.
            try {
                am.dispatchMediaKeyEvent(up);
            } catch (Throwable error) {
                return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void dispatchFallbackMediaCommand(int keyCode, String svcCmd) {
        // A second toggle via HomeSwitcher would undo a delivered play/pause.
        if (keyCode != 0 && dispatchAudioManagerMediaKey(keyCode)
                && keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            return;
        }
        if (svcCmd != null && !svcCmd.isEmpty()) {
            SwitcherClient.sendCarCommandAsync(svcCmd, "", null);
        }
    }

    private boolean ensureRemoteSlotBound(final RemoteMediaSlot slot) {
        if (slot == null) {
            return false;
        }
        if (slot.isConnected()) {
            return true;
        }
        long nowMs = SystemClock.elapsedRealtime();
        if (slot.binding) {
            if (slot.bindStartedAtMs > 0L && (nowMs - slot.bindStartedAtMs) < REMOTE_BIND_TIMEOUT_MS) {
                return true;
            }
            // Defensive cleanup if timeout handler has not yet fired
            slot.cancelBindTimeout();
            slot.bindSeq++;
            slot.binding = false;
            slot.bindStartedAtMs = 0L;
            slot.bindFailedUntilMs = nowMs + REMOTE_BIND_COOLDOWN_MS;
            if (slot.bound) {
                try {
                    appContext.unbindService(slot);
                } catch (Throwable ignored) {
                }
                slot.bound = false;
            }
            return false;
        }
        if (slot.bindFailedUntilMs > 0L && nowMs < slot.bindFailedUntilMs) {
            return false;
        }
        try {
            Intent bindIntent = new Intent(slot.action);
            PackageManager pm = appContext.getPackageManager();
            List<ResolveInfo> matches = pm.queryIntentServices(bindIntent, 0);
            if (matches != null && !matches.isEmpty() && matches.get(0).serviceInfo != null) {
                bindIntent.setComponent(new ComponentName(
                        matches.get(0).serviceInfo.packageName,
                        matches.get(0).serviceInfo.name));
            } else if (slot.packageHint != null && !slot.packageHint.isEmpty()) {
                bindIntent.setPackage(slot.packageHint);
            }
            boolean ok = appContext.bindService(bindIntent, slot, Context.BIND_AUTO_CREATE);
            if (ok) {
                slot.bound = true;
                slot.binding = true;
                slot.bindStartedAtMs = nowMs;
                slot.cancelBindTimeout();
                final int seq = ++slot.bindSeq;
                Runnable timeoutTask = new Runnable() {
                    @Override
                    public void run() {
                        if (slot.bindSeq != seq || !slot.binding || slot.isConnected()) {
                            return;
                        }
                        slot.bindTimeoutRunnable = null;
                        slot.binding = false;
                        slot.bindStartedAtMs = 0L;
                        slot.bindFailedUntilMs = SystemClock.elapsedRealtime() + REMOTE_BIND_COOLDOWN_MS;
                        if (slot.bound) {
                            try {
                                appContext.unbindService(slot);
                            } catch (Throwable ignored) {
                            }
                            slot.bound = false;
                        }
                        Integer queued = slot.pendingCmd;
                        int fbKey = slot.pendingFallbackKeyCode;
                        String fbSvc = slot.pendingFallbackSvcCmd;
                        slot.pendingCmd = null;
                        slot.pendingFallbackKeyCode = 0;
                        slot.pendingFallbackSvcCmd = null;
                        if (queued != null) {
                            dispatchFallbackMediaCommand(fbKey, fbSvc);
                        }
                    }
                };
                slot.bindTimeoutRunnable = timeoutTask;
                mainHandler.postDelayed(timeoutTask, REMOTE_BIND_TIMEOUT_MS);
            }
            return ok;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean sendRemoteSlotCommand(RemoteMediaSlot slot, int cmd, int fallbackKeyCode, String fallbackSvcCmd) {
        if (slot == null) {
            return false;
        }
        if (slot.dispatchAsync(cmd, fallbackKeyCode, fallbackSvcCmd)) {
            return true;
        }
        slot.pendingCmd = Integer.valueOf(cmd);
        slot.pendingFallbackKeyCode = fallbackKeyCode;
        slot.pendingFallbackSvcCmd = fallbackSvcCmd;
        boolean ok = ensureRemoteSlotBound(slot);
        if (!ok) {
            slot.pendingCmd = null;
            slot.pendingFallbackKeyCode = 0;
            slot.pendingFallbackSvcCmd = null;
        }
        return ok;
    }

    private void leaveBluetooth() {
        btEpoch++;
        btTransport.close();
        btRequestGeneration++;
        btAvrcpRequested = false;
        btRetryAt = 0L;
        closeBtProxy(btProfileId, btAvrcpProxy);
        btAvrcpProxy = null;
    }

    private static void closeBtProxy(int id, Object proxy) {
        if (id < 0 || !(proxy instanceof BluetoothProfile)) {
            return;
        }
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter != null) {
                adapter.closeProfileProxy(id, (BluetoothProfile) proxy);
            }
        } catch (Exception | LinkageError ignored) {
        }
    }

    private void ensureBtAvrcpProxy() {
        long now = SystemClock.elapsedRealtime();
        if (released || btAvrcpProxy != null || btAvrcpRequested || now < btRetryAt) {
            return;
        }
        btRetryAt = now + 3000L;
        final int generation = ++btRequestGeneration;
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                return;
            }
            final int profileId = resolveAvrcpControllerProfileId();
            if (profileId < 0) {
                btRequestGeneration++;
                return;
            }
            btAvrcpRequested = true;
            boolean accepted = adapter.getProfileProxy(appContext, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    if (released || generation != btRequestGeneration) {
                        closeBtProxy(profile, proxy);
                        return;
                    }
                    btProfileId = profile;
                    btAvrcpProxy = proxy;
                    btAvrcpRequested = false;
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    if (generation != btRequestGeneration) {
                        return;
                    }
                    btAvrcpProxy = null;
                    btAvrcpRequested = false;
                }
            }, profileId);
            if (!accepted) {
                btRequestGeneration++;
                btAvrcpRequested = false;
                return;
            }
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!released && generation == btRequestGeneration && btAvrcpRequested && btAvrcpProxy == null) {
                        btRequestGeneration++;
                        btAvrcpRequested = false;
                    }
                }
            }, 3000L);
        } catch (Exception | LinkageError unavailable) {
            btRequestGeneration++;
            btAvrcpRequested = false;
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
        // Keep the existing vendor fallback only when the named profile is absent.
        return 11;
    }

    private boolean stillBluetooth(int epoch, long sent) {
        return !released && btEpoch == epoch && "bt_audio".equals(currentState.sourceId)
                && SystemClock.elapsedRealtime() - sent < 1200L;
    }

    private void dispatchBluetooth(final int command, final String fallback) {
        if (released) {
            return;
        }
        final int epoch = btEpoch;
        final long sent = SystemClock.elapsedRealtime();
        final Gen5wBluetooth.Guard guard = new Gen5wBluetooth.Guard() {
            @Override
            public boolean active() {
                return stillBluetooth(epoch, sent);
            }
        };
        boolean direct = btTransport.prepare();
        if (!direct) {
            ensureBtAvrcpProxy();
        }
        Runnable dispatch = new Runnable() {
            @Override
            public void run() {
                if (!guard.active()) {
                    return;
                }
                try {
                    remoteCmdExecutor.execute(new Runnable() {
                        @Override
                        public void run() {
                            boolean toggle = command == BT_CMD_PLAY || command == BT_CMD_PAUSE;
                            if (btTransport.send(toggle, command == BT_CMD_NEXT, guard)) {
                                return;
                            }
                            Object proxy = btAvrcpProxy;
                            if (proxy != null) {
                                if (!btTransport.modeAllowsBluetooth() || !guard.active()) {
                                    return;
                                }
                                if (sendBtAvrcpCommand(proxy, command)) {
                                    return;
                                }
                            }
                            // AudioManager has no delivery result. Use just one system key.
                            if (btTransport.modeAllowsBluetooth() && guard.active()) {
                                SwitcherClient.sendCarCommandAsync(fallback, "", null);
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        };
        if (!direct && btAvrcpRequested && btAvrcpProxy == null) {
            mainHandler.postDelayed(dispatch, 250L);
        } else {
            dispatch.run();
        }
    }

    private boolean sendBtAvrcpCommand(Object proxy, int command) {
        try {
            Method m = proxy.getClass().getMethod("sendBTAudioCommand", int.class, int.class);
            Object result = m.invoke(proxy, Integer.valueOf(command), Integer.valueOf(0));
            return !Boolean.FALSE.equals(result);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof SecurityException) {
                return false;
            }
            // A remote error after dispatch is ambiguous. Never send a second toggle.
            return true;
        } catch (Exception | LinkageError missing) {
            return false;
        }
    }
}
