package net.ossrs.rtmp;

/**
 * Created by pedro on 10/07/19.
 *
 * Calculate video and audio bitrate per second
 */
public class BitrateManager {

  //private long bitrate;
  private long timeStamp = System.currentTimeMillis();
  //private long timeStamp = System.nanoTime() / 1000000;
  private final ConnectCheckerRtmp connectCheckerRtmp;

  public BitrateManager(ConnectCheckerRtmp connectCheckerRtsp) {
    this.connectCheckerRtmp = connectCheckerRtsp;
  }

  /*public synchronized void calculateBitrate(long size) {
    bitrate += size;
    if (System.currentTimeMillis() - timeStamp >= 1000) {
    //if ((System.nanoTime() / 1000000) - timeStamp >= 1000) {
      connectCheckerRtmp.onNewBitrateRtmp(bitrate);
      timeStamp = System.currentTimeMillis();
      //timeStamp = System.nanoTime() / 1000000;
      bitrate = 0;
    }
  }*/

  public synchronized void calculateBitrate() {
    if (System.currentTimeMillis() - timeStamp >= 1000) {
      connectCheckerRtmp.onNewBitrateRtmp();
      timeStamp = System.currentTimeMillis();
    }
  }
}
