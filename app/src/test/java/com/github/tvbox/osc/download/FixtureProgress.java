package com.github.tvbox.osc.download;

import java.io.InputStream;

import okhttp3.Call;

final class FixtureProgress implements DownloadProgress {
    String validator;
    @Override public boolean isCancelled() { return false; }
    @Override public void onProgress(long downloaded, long total) { }
    @Override public void onHlsBytesReceived(long count) { }
    @Override public void onValidator(String value) { validator = value; }
    @Override public void onCall(Call call) { }

    // ffmpeg lavfi color, four H.264 frames at 4 fps per clip. The second fragment
    // starts at 1 second (tfdt 16384), carries in-band SPS/PPS and changes resolution.
    static byte[] media(String filename) throws Exception {
        try (InputStream input = FixtureProgress.class.getResourceAsStream("/download/" + filename)) {
            okio.Buffer buffer = new okio.Buffer();
            buffer.readFrom(input);
            return buffer.readByteArray();
        }
    }
}
