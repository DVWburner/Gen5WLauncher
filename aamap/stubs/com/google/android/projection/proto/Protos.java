// SPDX-License-Identifier: Apache-2.0
// Compile-only signature stub for HKMC_GPM; never packaged into HomeMap.dex.
package com.google.android.projection.proto;

public final class Protos {
    public static final class VideoConfiguration {}
    public enum VideoCodecResolutionType {
        VIDEO_800x480, VIDEO_1280x720;
        public final int getNumber() { return ordinal() + 1; }
    }
    public enum MediaCodecType {
        MEDIA_CODEC_VIDEO_H264_BP;
        public final int getNumber() { return 3; }
    }
}
