package com.example.telecom.shizuku;

import android.os.ParcelFileDescriptor;

interface IShizukuAudioInjector {
    void destroy() = 16777114;
    int getProcessUid() = 1;
    boolean hasTelephonyOutputDevice() = 2;
    String playToTelephony(in ParcelFileDescriptor audioFd, float speed, float volume) = 3;
    void setLiveSpeed(float speed) = 4;
    void setLiveVolume(float volume) = 5;
    void stopPlayback() = 6;
    boolean isPlaying() = 7;
    int getCurrentPositionMs() = 8;
    int getDurationMs() = 9;
    int getPlaybackState() = 10;
    boolean resumeIfPaused() = 11;
    String getLastRouteInfo() = 12;
}
