// SPDX-License-Identifier: Apache-2.0
// Compile-only signature stub for HKMC_GPM; never packaged into HomeMap.dex.
package com.google.android.projection.protocol;

import com.google.android.projection.proto.Protos;

public class VideoSink {
    private final ProjectionListener mProjectionListener;

    public interface ProjectionListener {
        void onCodecConfig(byte[] data);
        void onCodecSetup();
        void onPreparedVideo();
        void onProjectionUpdate(VideoFrame frame);
        void onSourceVideoConfigChanged(int w, int h, Protos.VideoConfiguration config);
        void onVideoFocusModeChange(int mode, int reason);
        void onVideoFocusRequest(int mode, int reason);
    }

    public VideoSink(GalReceiver receiver, ProjectionListener listener) { mProjectionListener = listener; }
    public boolean init(int id, long nativeReceiver) { return false; }
    public boolean register() { return false; }
    public void shutdown() { }
    public void setVideoFocus(int mode, int reason, boolean unsolicited) { }
    public void setSurface(android.view.Surface surface, int w, int h) { }
    public void sourceVideoConfigCallback(int index) { }
    void nativeAddSupportedConfiguration(int size, int rate, int marginW, int marginH, int density, int realDensity, int a, int b) { }
    void nativeAddSupportedConfiguration(int size, int rate, int marginW, int marginH, int density, int realDensity, int a, int b, int c) { }
    void nativeSetVideoFocus(int mode, boolean unsolicited) { }
    void nativeSetCodecType(int type) { }
}
