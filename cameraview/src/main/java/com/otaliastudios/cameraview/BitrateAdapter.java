package com.otaliastudios.cameraview;

import net.ossrs.rtmp.SrsFlvMuxer;

/**
 * Created by pedro on 11/07/19.
 */
public class BitrateAdapter {

    private static String frameText = "",videoFrameText="";
    private SrsFlvMuxer flvMuxer;

    public interface Listener {
        void onBitrateAdapted(long bitrate);
    }

    private long newBitRate;
    private long averageBitrate;
    private long averageBitrateOld;
    private long midYT;
    private long prevAvgBitrate = 0;
    private int cont;
    private final Listener listener;
    private long minYT = 0;
    private long maxYT = 0;
    private long boostYT = 0;
    private int mWidth = 1920;

    public BitrateAdapter(Listener listener) {
        this.listener = listener;
        CameraLog.getInstance().d("TestYT BitrateAdapter1 constructor");
        reset();
    }

    public void setBitrate(int width, int frames) {
        CameraLog.getInstance().d("TestYT setBitrate width: " + width + ", fps: " + frames);
        mWidth = width;
        if (frames == 60) {
            if (width == 1920) {
                minYT = 2250 * 1024; //4500
                maxYT = 9000 * 1024;
            } else {
                minYT = 1000 * 1024; //2250
                maxYT = 6000 * 1024;
            }
        } else {
            switch (width) {
                case 1920:
                    minYT = 1500 * 1024; //3000
                    maxYT = 6000 * 1024;
                    break;
                case 1280:
                    minYT = 500 * 1024; //1500
                    maxYT = 4000 * 1024;
                    break;
                case 854:
                    minYT = 400 * 1024; //500
                    maxYT = 2000 * 1024;
                    break;
                default:
                    minYT = 400 * 1024;
                    maxYT = 1000 * 1024;
                    break;
            }
        }
        midYT = (minYT + maxYT) / 2;
        boostYT = (long) (maxYT * 1.3);
        CameraLog.getInstance().d("### minYT: " + (minYT / 1024) + " maxYT: " + (maxYT / 1024) + " midYT: " + (midYT / 1024) + " boostYT: " + (boostYT / 1024));
    }

    public void adaptBitrate(long actualBitrate, SrsFlvMuxer srsFlvMuxer) {
        //CameraLog.getInstance().d("### averageBitrate: " + (averageBitrate / 1024) +"  minYT: "+(minYT / 1024) + " maxYT: " + (maxYT / 1024) + " midYT: " + (midYT / 1024) + " boostYT: " + (boostYT / 1024));
        averageBitrate += actualBitrate;
        averageBitrate /= 2;
        //CameraLog.getInstance().d("### actualBitrate: " + (actualBitrate / 1024) + ", averageBitrate: " + (averageBitrate / 1024));
        cont++;
        if (cont >= 5) {
            if (listener != null) {
                int droppedAudioFrames = srsFlvMuxer.bufferedAudioFrames();
                int droppedVideoFrames = srsFlvMuxer.bufferedVideoFrames();
                videoFrameText = "Video Frames Dropped:" +  droppedVideoFrames;
                if (droppedAudioFrames > 50) {
                    CameraLog.getInstance().e("### audio packet drop "+srsFlvMuxer.bufferedAudioFrames()+" averageBitrate: " + averageBitrate/1024);
                    if (averageBitrate <= minYT) {
                        frameText = "droppedAudioFrames > 50 averageBitrate <= minYT";
                        newBitRate = (long) (averageBitrate * 0.5);
                        CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate <= minYT) " +
                                "Reduced 50% of Upload to accommodate more Audio: " + newBitRate / 1024);
                        listener.onBitrateAdapted(newBitRate);
                    } else if (averageBitrate < maxYT) {
                        //if(mWidth >= 1280) {
                        if (droppedAudioFrames >= 1000) {
                            newBitRate = (long) (averageBitrate * 0.3);
                            CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate < maxYT) " +
                                    "and droppedAudioFrames >= 1000 Reduced 70% of Upload to accommodate more Audio: " + newBitRate / 1024);
                        } else {
                            newBitRate = (long) (averageBitrate * 0.5);
                            CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate < maxYT) " +
                                    "and droppedAudioFrames < 1000 Reduced 50% of Upload to accommodate more Audio: " + newBitRate / 1024);
                        }
                        /*} else {
                            newBitRate = (long) (averageBitrate * 0.5);
                            CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate < midYT) (mWidth < 1280) Reduced 50% of Upload to accommodate more Audio: " + newBitRate / 1024);
                        }*/
                        listener.onBitrateAdapted(newBitRate);
                    } else {
                        if (droppedAudioFrames > 1000) {
                            newBitRate = (long) (averageBitrate * 0.2);
                            frameText = "droppedAudioFrames >= 1000 averageBitrate Reduced 80%";
                            CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate >= maxYT) " +
                                    " and droppedAudioFrames > 1000 Reduced 80% of Upload to accommodate more Audio:" + newBitRate / 1024);
                        } else {
                            newBitRate = (long) (averageBitrate * 0.5); //Reduced 50% of Upload to accommodate more Audio
                            frameText = "droppedAudioFrames >= 1000 averageBitrate Reduced 60%";
                            CameraLog.getInstance().d("TestYT audio packet drop (averageBitrate >= maxYT) " +
                                    "and droppedAudioFrames < 1000 Reduced 50% of Upload to accommodate more Audio:" + newBitRate / 1024);
                        }
                        listener.onBitrateAdapted(newBitRate);
                    }
                } else if ((averageBitrate <= maxYT) || (averageBitrate >= boostYT)) {
                    frameText = "(averageBitrate <= maxYT) || (averageBitrate >= boostYT)";
                    newBitRate = getBitrateAdapted(averageBitrate);
                    averageBitrateOld = averageBitrate;
                    CameraLog.getInstance().d("### checking prevAvgBitrate --->" + (prevAvgBitrate / 1024) + " with newBitRate: " + (newBitRate / 1024));
                    if (prevAvgBitrate != newBitRate) {
                        if (newBitRate < midYT) {
                            frameText = "newBitRate < midYT";
                            prevAvgBitrate = newBitRate;
                            CameraLog.getInstance().d("### newBitRate != prevAvgBitrate--&&----newBitRate < midYT: " + newBitRate / 1024);
                            listener.onBitrateAdapted(newBitRate);
                        } else if ((Math.abs(prevAvgBitrate - newBitRate)) >= 102400) { //Setting New bitrate only difference +/- 100Kb of previous bitrate
                            frameText = "(Math.abs(prevAvgBitrate - newBitRate)) >= 102400";
                            prevAvgBitrate = newBitRate;
                            CameraLog.getInstance().d("### newBitRate != prevAvgBitrate--&&----Math.abs(prevAvgBitrate - newBitRate)) >= 102400: " + newBitRate / 1024);
                            listener.onBitrateAdapted(newBitRate);
                        } else{
                            frameText = "Not met initial bitrate differance";
                            CameraLog.getInstance().d("### Not met initial bitrate differance");
                        }
                    } else {
                        frameText = "no difference in bitrate so not setting ";
                        CameraLog.getInstance().e("### no difference in bitrate so not setting ");
                    }
                } else {
                    frameText = "(averageBitrate <= maxYT) || (averageBitrate >= boostYT) else";
                    newBitRate = maxYT;
                    CameraLog.getInstance().d("### (avgRealBitrate > maxYT && avgRealBitrate < boostYT): "+(newBitRate/1024));
                    listener.onBitrateAdapted(newBitRate);
                }
                reset();
            } else{
                frameText = "(averageBitrate <= maxYT) || (averageBitrate >= boostYT) else";
                CameraLog.getInstance().d("### No listener BitrateAdapter!!!!!!!!!:");
            }
        }
    }

    private String  getAudioFrameText(SrsFlvMuxer srsFlvMuxer){
        if(srsFlvMuxer!=null){
            int droppedAudioFrames = srsFlvMuxer.bufferedAudioFrames();
            long addedAudioFrames = srsFlvMuxer.getAddedAudioFrames();
            long sentAudioFrames = srsFlvMuxer.getSentAudioFrames();
            return  " addedAudio="+addedAudioFrames +  " sentAudio="+sentAudioFrames + " droppedAudio="+ droppedAudioFrames;
        }
      return "";
    }

    private String getVideoFramesText(SrsFlvMuxer srsFlvMuxer){
        if(srsFlvMuxer!=null){
            int droppedVideoFrames = srsFlvMuxer.bufferedVideoFrames();
            long addedVideoFrames = srsFlvMuxer.getAddedVideoFrames();
            long sentVideoFrames = srsFlvMuxer.getSentVideoFrames();
            return  " addedVideo="+addedVideoFrames +  " sentVideo="+sentVideoFrames + " droppedVideo="+ droppedVideoFrames;
        }
        return "";
    }

    private long getBitrateAdapted(long avgRealBitrate) {
        //CameraLog.getInstance().d("### getBitrateAdapted called with :" + (avgRealBitrate / 1024) + ",averageBitrateOld: " + averageBitrateOld / 1024);
        newBitRate = 0;
        if (avgRealBitrate <= minYT) {
//            if (++minYTcont > 3) {
//                newBitRate = avgRealBitrate;
//                minYTcont = 0;
//                CameraLog.getInstance().d("TestYT (++minYTcount > 3) - newBitRate:" + (newBitRate/1024) + " " + (newBitRate / 1048576f));
//            } else
//                newBitRate = minYT;
            frameText = "avgRealBitrate <= minYT";
            newBitRate = (long) (avgRealBitrate + minYT * 0.1);
            CameraLog.getInstance().d("### (avgRealBitrate <= minYT) - newBitRate:" + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
        } else if (avgRealBitrate < midYT) {
            frameText = "avgRealBitrate < midYT";
            newBitRate = (long) (avgRealBitrate + midYT * 0.1);
            if (newBitRate >= maxYT) {
                newBitRate = maxYT;
                CameraLog.getInstance().d("### (avgRealBitrate < midYT) assigning max Newbitrate  " + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
            }
            CameraLog.getInstance().d("### (avgRealBitrate > minYT && avgRealBitrate < midYT) Newbitrate  " + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
        } else if (avgRealBitrate < maxYT && avgRealBitrate > midYT) {
            frameText = "avgRealBitrate < maxYT && avgRealBitrate > midYT";
            if (mWidth == 1920 && (averageBitrate / 1024) >= 3750) {
                frameText = "mWidth == 1920 && (averageBitrate / 1024) >= 3750";
                CameraLog.getInstance().d("### (avgRealBitrate < maxYT && avgRealBitrate > midYT)  mWidth == 1920 && (averageBitrate/1024) >= 3750 ");
                if (Math.abs(averageBitrateOld - averageBitrate) >= 1024000)  //1000kbps
                {
                    frameText = "Math.abs(averageBitrateOld - averageBitrate) >= 1024000";
                    newBitRate = (long) (averageBitrateOld + midYT * 0.05);
                    CameraLog.getInstance().d("### mWidth == 1920 && (averageBitrate/1024) >3750 with 1MBPS sudden change");
                } else {
                    frameText = "Math.abs(averageBitrateOld - averageBitrate) >= 1024000 else";
                    newBitRate = (long) (averageBitrateOld + midYT * 0.1);
                    CameraLog.getInstance().d("### avgRealBitrate < maxYT && avgRealBitrate > midYT newBitRate midYT * 0.1");
                }
            } else {
                frameText = "Math.abs(averageBitrateOld - averageBitrate) >= 1024000 else";
                newBitRate = (long) (avgRealBitrate + midYT * 0.1);
            }
            if (newBitRate >= maxYT) {
                frameText = "newBitRate >= maxYT";
                newBitRate = maxYT;
                CameraLog.getInstance().d("### newBitRate >= maxYT  newBitRate = maxYT;");
            }
            CameraLog.getInstance().d("### (avgRealBitrate < maxYT && avgRealBitrate > midYT) Newbitrate  " + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
        } else if (avgRealBitrate < maxYT && avgRealBitrate == midYT) {
            frameText = "avgRealBitrate < maxYT && avgRealBitrate == midYT";
            newBitRate = (long) (avgRealBitrate + midYT * 0.1);
            if (newBitRate >= maxYT) {
                newBitRate = maxYT;
                CameraLog.getInstance().d("### avgRealBitrate < maxYT && avgRealBitrate == midYT newBitRate = maxYT;");
            }
            CameraLog.getInstance().d("### (avgRealBitrate > maxYT && avgRealBitrate == midYT) - newBitRate:" + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
        } else if (avgRealBitrate > maxYT) {
            frameText = "avgRealBitrate > maxYT";
            newBitRate = maxYT;
            CameraLog.getInstance().d("### (avgRealBitrate > maxYT ) - newBitRate:" + (newBitRate / 1024) + " " + (newBitRate / 1048576f));
        } else{
            CameraLog.getInstance().e("### getBitrateAdapted called with NO CONDITION");
            frameText = "getBitrateAdapted called with NO CONDITION";
        }
        return newBitRate;
    }

    public void reset() {
        averageBitrate = 0;
        cont = 0;
    }

    public static String getFrameText(){
        return frameText;
    }

    public static String getVideoFrameText(){
        return videoFrameText;
    }

 /*   private long OldGetBitrateAdapted(int bitrate) {
        //reduce bitrate 10%
        CameraLog.getInstance().d("TestBR" + "TestBR Mb/s bitrate: " + (bitrate / 1024f / 1024f) + " oldBitrate:" + (newBitRate / 1024f / 1024f) + " maxBitrate:" + (maxBitrate / 1024f / 1024f));
        if (bitrate < newBitRate * 0.65) {
            newBitRate -= maxBitrate * 0.1;
            if (newBitRate < maxBitrate * 0.1) newBitRate = (long) (maxBitrate * 0.1);
            CameraLog.getInstance().d("TestBR" + "TestBR Mb/s Reduce bitrate 10%-- oldBitrate:" + (newBitRate / 1024f / 1024f) + " maxBitrate:" + (maxBitrate / 1024f / 1024f));
            return newBitRate;
            //increase bitrate 10%
        } else {
            newBitRate += maxBitrate * 0.1;
            if (newBitRate > maxBitrate) newBitRate = maxBitrate;
            CameraLog.getInstance().d("TestBR" + "TestBR Mb/s increase bitrate 10%-- oldBitrate:" + (newBitRate / 1024f / 1024f) + " maxBitrate:" + (maxBitrate / 1024f / 1024f));
            return newBitRate;
        }
    }*/

}