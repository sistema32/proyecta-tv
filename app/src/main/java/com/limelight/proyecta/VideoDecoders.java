package com.limelight.proyecta;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;

/**
 * How many videos this TV can decode at once with its hardware decoder. Split screen (two
 * computers on one TV, roadmap 7.1) needs at least two; this is measured on every TV so IT
 * knows which rooms could use it.
 */
final class VideoDecoders {
    static final class Support {
        /** Videos at once (0 if there is no hardware decoder for this format). */
        final int instances;
        final int maxWidth;
        final int maxHeight;

        Support(int instances, int maxWidth, int maxHeight) {
            this.instances = instances;
            this.maxWidth = maxWidth;
            this.maxHeight = maxHeight;
        }
    }

    private static Support avc;
    private static Support hevc;

    private VideoDecoders() {}

    static synchronized Support avc() {
        if (avc == null) {
            avc = measure(MediaFormat.MIMETYPE_VIDEO_AVC);
        }
        return avc;
    }

    static synchronized Support hevc() {
        if (hevc == null) {
            hevc = measure(MediaFormat.MIMETYPE_VIDEO_HEVC);
        }
        return hevc;
    }

    /**
     * Opens H.264 1080p decoders at once, up to max, and counts how many start: what the chip
     * really allows (the declared number is often optimistic). Not while a video plays.
     */
    static int tryAtOnce(int max) {
        java.util.List<android.media.MediaCodec> open = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < max; i++) {
                android.media.MediaCodec c = null;
                try {
                    MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080);
                    String name = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(f);
                    if (name == null || !isHardware(name)) {
                        break;
                    }
                    c = android.media.MediaCodec.createByCodecName(name);
                    c.configure(f, null, null, 0);
                    c.start();
                    open.add(c);
                } catch (java.io.IOException | RuntimeException e) {
                    if (c != null) {
                        c.release();
                    }
                    break;
                }
            }
            return open.size();
        } finally {
            for (android.media.MediaCodec c : open) {
                try {
                    c.stop();
                } catch (RuntimeException ignored) {}
                c.release();
            }
        }
    }

    /** True for a decoder made by the chip, not Android's software one. */
    static boolean isHardware(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.")
                || n.endsWith(".sw") || n.contains("ffmpeg"));
    }

    private static Support measure(String mime) {
        int best = 0, width = 0, height = 0;
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) {
                    continue;
                }
                boolean hardware = Build.VERSION.SDK_INT >= 29 ? info.isHardwareAccelerated() : isHardware(info.getName());
                if (!hardware) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (!type.equalsIgnoreCase(mime)) {
                        continue;
                    }
                    MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
                    int instances = Build.VERSION.SDK_INT >= 23 ? caps.getMaxSupportedInstances() : 1;
                    MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
                    if (instances > best) {
                        best = instances;
                        if (video != null) {
                            width = video.getSupportedWidths().getUpper();
                            height = video.getSupportedHeights().getUpper();
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            return new Support(0, 0, 0);
        }
        return new Support(best, width, height);
    }
}
