package com.otaliastudios.cameraview;

public interface StatsListener {
    public void onBitrate(long bitrate);
    public void onNetworkSpeed(float speed);
    public void onDisconnectRtmp();
    public void onConnectRtmp(String url);
    public void onConnectionFailRtmp(boolean isSuccess, String reason);
    public void onNoAudioConnection();
    public boolean isEncoderStarted(boolean isStarted);

}
