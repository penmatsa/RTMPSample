package com.otaliastudios.cameraview.video.encoding;

import static com.microsoft.appcenter.utils.HandlerUtils.runOnUiThread;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaMuxer.OutputFormat;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.microsoft.appcenter.analytics.Analytics;
import com.otaliastudios.cameraview.BitrateAdapter;
import com.otaliastudios.cameraview.CameraLog;
import com.otaliastudios.cameraview.PreferenceUtil;
import com.otaliastudios.cameraview.StatsListener;
import com.otaliastudios.cameraview.internal.WorkerHandler;

import net.ossrs.rtmp.ConnectCheckerRtmp;
import net.ossrs.rtmp.SrsFlvMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * The entry point for encoding video files.
 * <p>
 * The external API is simple but the internal mechanism is not easy. Basically the engine
 * controls a {@link MediaEncoder} instance for each track (e.g. one for video, one for audio).
 * <p>
 * 1. We prepare the MediaEncoders: {@link MediaEncoder#prepare(Controller, long)}
 * MediaEncoders can be prepared synchronously or not.
 * <p>
 * 2. Someone calls {@link #start()} from any thread.
 * As a consequence, we start the MediaEncoders: {@link MediaEncoder#start()}.
 * <p>
 * 3. MediaEncoders do not start synchronously. Instead, they call
 * {@link Controller#notifyStarted(MediaFormat)} when they have a legit format,
 * and we keep track of who has started.
 * <p>
 * 4. When all MediaEncoders have started, we actually start the muxer.
 * <p>
 * 5. Someone calls {@link #stop()} from any thread.
 * As a consequence, we stop the MediaEncoders: {@link MediaEncoder#stop()}.
 * <p>
 * 6. MediaEncoders do not stop synchronously. Instead, they will stop reading but
 * keep draining the codec until there's no data left. At that point, they can
 * call {@link Controller#notifyStopped(int)}.
 * <p>
 * 7. When all MediaEncoders have been released, we actually stop the muxer and notify.
 * <p>
 * There is another possibility where MediaEncoders themselves want to stop, for example
 * because they reach some limit or constraint (e.g. max duration). For this, they should
 * call {@link Controller#requestStop(int)}. Once all MediaEncoders have stopped, we will
 * actually call {@link #stop()} on ourselves.
 */
@RequiresApi(api = Build.VERSION_CODES.JELLY_BEAN_MR2)
public class MediaEncoderEngine {
    private File mOutputFile;

    /**
     * Receives the stop event callback to know when the video
     * was written (or what went wrong).
     */
    public interface Listener {

        /**
         * Called when encoding started.
         */
        @EncoderThread
        void onEncodingStart();

        /**
         * Called when encoding stopped. At this point the muxer or the encoders might still be
         * processing data, but we have stopped receiving input (recording video and audio frames).
         * Actually, we will stop very soon.
         * <p>
         * The {@link #onEncodingEnd(int, Exception)} callback will soon be called
         * with the results.
         */
        @EncoderThread
        void onEncodingStop();

        /**
         * Called when encoding ended for some reason.
         * If there's an exception, it failed.
         *
         * @param reason the reason
         * @param e      the error, if present
         */
        @EncoderThread
        void onEncodingEnd(int reason, @Nullable Exception e);
    }

    //private final static String TAG = MediaEncoderEngine.class.getSimpleName();
    //private static final boolean DEBUG_PERFORMANCE = true;

    @SuppressWarnings("WeakerAccess")
    public final static int END_BY_USER = 0;
    public final static int END_BY_MAX_DURATION = 1;
    public final static int END_BY_MAX_SIZE = 2;

    private final List<MediaEncoder> mEncoders = new ArrayList<>();
    private MediaMuxer mMediaMuxer;
    private SrsFlvMuxer srsFlvMuxer;
    private int mStartedEncodersCount = 0;
    private int mStoppedEncodersCount = 0;

    private long mLastPresentationTimeUs = -1;

    private static long mSegmentDurationUsec;
    private long segmentDurationMin = 900;

    private static int mSegmentIndex = 2;

    @SuppressWarnings("FieldCanBeLocal")
    private final Controller mController = new Controller();
    private final WorkerHandler mControllerThread = WorkerHandler.get("EncoderEngine");
    private final Object mControllerLock = new Object();
    private Listener mListener;
    private int mEndReason = END_BY_USER;
    private int mPossibleEndReason;
    private final String url;

    private int atrack = -1;
    private int vtrack = -1;
    private BitrateAdapter bitrateAdapter;

    private long initialTotalUploadBytes = 0L;
    private long previousCheckTimeMs = 0L;
    private long lastTotalUploadBytes = 0;

    private boolean mMediaMuxerStarted = false;
    private boolean isNetConnected = false;
    private boolean isMobile = false;
    private boolean isWifi = false;
    private boolean isEthernet = false;
    private boolean isRTMPconnected = false;
    private boolean isRTMPConnectionSuccess = false;
    private boolean isSsrsFlvMuxerConnected = false;
    private boolean isSsrsFlvMuxerRestarted = false;
    private final boolean isOnlyRec;
    private final boolean isOnlyStream;
    private boolean isEncoderStoped = false;

    private ByteBuffer frameBuffer;
    private final MediaCodec.BufferInfo mInfo = new MediaCodec.BufferInfo();
    private final Context appContext;
    private final StatsListener mStatsListener;

    /**
     * Creates a new engine for the given file, with the given encoders and max limits,
     * and listener to receive events.
     *
     * @param file         output file
     * @param videoEncoder video encoder to use
     * @param audioEncoder audio encoder to use
     * @param maxDuration  max duration in millis
     * @param maxSize      max size
     * @param listener     a listener
     */
    public MediaEncoderEngine(@NonNull File file, @NonNull final VideoMediaEncoder videoEncoder,
                              @Nullable AudioMediaEncoder audioEncoder, final int maxDuration,
                              final long maxSize, String rtmpUrl, final Context context, boolean isStr,
                              boolean isRec, @Nullable Listener listener, final StatsListener statsListener) {
        mListener = listener;
        mStatsListener = statsListener;
        appContext = context;
        mEncoders.add(videoEncoder);
        mOutputFile = file;
        isOnlyRec = isRec;
        isOnlyStream = isStr;
        url = rtmpUrl;

        if (isOnlyRec) {
            int videosize = PreferenceUtil.getInstance().getIntSharedPref(context, "video_size");
            setVideoDuration(videosize);
        } else if (isOnlyStream) {
            segmentDurationMin = 0;
        } else {
            segmentDurationMin = 900;
        }


        CameraLog.getInstance().i("isRec: " + isOnlyRec + ", isStreamOnly: " + isOnlyStream + ", File: " + file.toString());
        if (audioEncoder != null) {
            mEncoders.add(audioEncoder);
        }
        /*if (Build.VERSION.SDK_INT >= 21) {
            List<MediaCodecInfo> encoders = getDeviceEncoders();
            mVideoEncoder = findDeviceEncoder(encoders, "video/avc", MODE_PREFER_HARDWARE, 0);
        }*/
        try {
            CameraLog.getInstance().i("Test changed video format");
            mSegmentDurationUsec = segmentDurationMin * 1000000;
            mMediaMuxer = new MediaMuxer(mOutputFile.getAbsolutePath(),
                    OutputFormat.MUXER_OUTPUT_MPEG_4);
            //TODO: init srs muxer
            srsFlvMuxer = new SrsFlvMuxer(appContext, new ConnectCheckerRtmp() {
                @Override
                public void onConnectionSuccessRtmp() {
                    isRTMPconnected = true;
                    isRTMPConnectionSuccess = true;
                    CameraLog.getInstance().i(" @@@ Test onConnectionSuccessRtmp----> ");
                    //Adaptive Bitrate changes
                    bitrateAdapter = new BitrateAdapter(new BitrateAdapter.Listener() {
                        @Override
                        public void onBitrateAdapted(long bitrate) {

                            if (videoEncoder.mMediaCodec != null) {
                                //MediaCodecInfo.CodecCapabilities capabilities = getVideoEncoder().mMediaCodec.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
                                //setVideoBitrateOnFly((int) bitrate);
                                Bundle bundle = new Bundle();
                                CameraLog.getInstance().e("TestYT setVideoBitrateOnFly inside try: " + ", (int)bitrate: " + bitrate + "  EncodedBitRate().." + videoEncoder.getEncodedBitRate());
                                bundle.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, (int) bitrate);
                                videoEncoder.mMediaCodec.setParameters(bundle);

                                if (mStatsListener != null) {
                                    mStatsListener.onBitrate(bitrate);
                                }
                            }
                        }
                    });

                    bitrateAdapter.setBitrate(videoEncoder.mConfig.width, videoEncoder.mConfig.frameRate);
                    isInternetIsConnected(appContext);
                    mStatsListener.onConnectRtmp(url);
                    //startStreamHealth();
                }

                @Override
                public void onConnectionFailedRtmp(@NonNull String reason) {
                    CameraLog.getInstance().d("TestYT onConnectionFailedRtmp" + reason);

                    boolean isIPCamera = PreferenceUtil.getInstance().getBooleanSharedPref(appContext, "ip_camera", false);
                    CameraLog.getInstance().d("TestYT onConnectionFailedRtmp isIPCamera?" + isIPCamera);
                    if (isIPCamera) return;

                    if (isRTMPconnected) {
                        final boolean[] srsFlvMuxerStarted = {false};
                        isSsrsFlvMuxerConnected = false;
                        if (!isEncoderStoped) {
//                    if (reason.contains("Broken pipe") || reason.contains("Socket closed")) {
                            isRTMPconnected = false;
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isOnlyRec && !isOnlyStream) {
                                        // Toast.makeText(appContext, "Lost Internet/Data Connection - Record is in-progress", Toast.LENGTH_LONG).show();
                                        Analytics.trackEvent("Lost Internet/Data Connection  - Record is in-progress");
                                    } else if (isOnlyStream) {
                                        //  Toast.makeText(appContext, "Lost Internet/Data Connection - Streaming is Paused", Toast.LENGTH_LONG).show();
                                        Analytics.trackEvent("Lost Internet/Data Connection - Streaming is Paused");
                                    }

                                    new CountDownTimer(1000000, 5000) {
                                        boolean isTimerFirstHit = false;

                                        @Override
                                        public void onTick(long millisUntilFinished) {

                                            if (!isTimerFirstHit) {
                                                srsFlvMuxer.stop();
                                                isTimerFirstHit = true;
                                                return;
                                            }
                                            CameraLog.getInstance().d("TestYT millisUntilFinished " + millisUntilFinished + isEncoderStoped);
                                            if (isEncoderStoped) {
                                                CameraLog.getInstance().d("TestYT forcefully killing Timmer as Encoders are already Stopped");
                                                cancel();
                                            }
                                            if (isInternetIsConnected(appContext)) {
                                                if ((isMobile || isWifi || isEthernet) && !srsFlvMuxerStarted[0]) {
                                                    // Toast.makeText(appContext, " Connection established - Streaming started ", Toast.LENGTH_LONG).show();
                                                    CameraLog.getInstance().d("TestYT isInternetIs isMobile=" + isMobile + " isWifi " + isWifi + " isEthernet " + isEthernet);
                                                    Analytics.trackEvent("TestYT Connection established - Streaming is back: isMobile=" + isMobile + " isWifi " + isWifi + " isEthernet " + isEthernet);
                                                    srsFlvMuxer.start(url);
                                                    srsFlvMuxerStarted[0] = true;
                                                    isSsrsFlvMuxerRestarted = true;
                                                }
                                                if (srsFlvMuxer.isConnected()) {
                                                    isSsrsFlvMuxerConnected = true;
                                                    CameraLog.getInstance().d("TestYT  forcefully killing Timmer as rtmp connection established");
                                                    cancel();
                                                }
                                            } else {
                                                CameraLog.getInstance().d("TestYT Data/Internet connection failed trying another after 5 sec");
                                            }
                                        }

                                        @Override
                                        public void onFinish() {
                                            CameraLog.getInstance().d("TestYT !!!!!!Data/Internet Connection is NOT Estalished within specified WAIT interval - streaming stopped!!!");
                                            Analytics.trackEvent("TestYT !!!!!!Data/Internet  is NOT Estalished within specified WAIT interval - streaming stopped!!!");
                                            cancel();
                                        }
                                    }.start();
                                }
                            });
                        }
                    } else {
                        CameraLog.getInstance().d("TestYT Already consider onConnectionFailedRtmp scenario with other reason, current: " + reason);

                        if (mStatsListener != null) {
                            CameraLog.getInstance().d("TestYT Already consider onConnectionFailedRtmp");
                            mStatsListener.onConnectionFailRtmp(isRTMPConnectionSuccess, reason);
                        }
                    }
                }

                @Override
                public void onNewBitrateRtmp() {
//                    CameraLog.getInstance().d("TestYT onNewBitrateRtmp ------->");
                    long uploadedBytesSoFar = 0;
                    long nowMs = System.currentTimeMillis();

                    if (isNetConnected && isMobile) {
                        uploadedBytesSoFar = TrafficStats.getMobileTxBytes() - initialTotalUploadBytes;
                    } else if (isNetConnected && (isWifi || isEthernet)) {
                        uploadedBytesSoFar = TrafficStats.getTotalTxBytes() - TrafficStats.getMobileTxBytes() - initialTotalUploadBytes;
                    }


                    long bytesDiff = 0;
                    if (lastTotalUploadBytes > uploadedBytesSoFar) {
                        bytesDiff = lastTotalUploadBytes - uploadedBytesSoFar;
                    } else if (lastTotalUploadBytes < uploadedBytesSoFar) {
                        bytesDiff = uploadedBytesSoFar - lastTotalUploadBytes;
                    }
                    float timeDiff = (nowMs - previousCheckTimeMs) / 1000f;
                    float realUploadSpeed = (bytesDiff * 8f) / timeDiff;
                    CameraLog.getInstance().d("TestYT isMobile: " + isMobile + " isWifi: " + isWifi + " --- Real upload speed: " + (realUploadSpeed / 1024) + " realUploadSpeed in mbps: " + (realUploadSpeed / 1048576f));
                    //Analytics.trackEvent("TestYT isMobile: " + isMobile + " isWifi: " + isWifi + " realUploadSpeed in mbps: " + (realUploadSpeed / 1048576f));
                    if (realUploadSpeed != 0) {
                        CameraLog.getInstance().d("realUploadSpeed!= 0");
                        bitrateAdapter.adaptBitrate((long) realUploadSpeed, srsFlvMuxer);
                        if (mStatsListener != null)
                            mStatsListener.onNetworkSpeed(realUploadSpeed);
                    }
//                    else{
//                        runOnUiThread(new Runnable() {
//                            @Override
//                            public void run() {
//                                Toast.makeText(appContext, "No Internet and realUploadSpeed == 0", Toast.LENGTH_LONG).show();
//                            }
//                        });
//                    }

                    previousCheckTimeMs = nowMs;
                    lastTotalUploadBytes = uploadedBytesSoFar;
                }

                @Override
                public void onDisconnectRtmp() {
                    CameraLog.getInstance().d("@@@ TestYT onDisconnectRtmp");
                }

                @Override
                public void onAuthErrorRtmp() {
                }

                @Override
                public void onAuthSuccessRtmp() {
                }
            });
            CameraLog.getInstance().i("Test SrsFlvMuxer initiated");
        } catch (IOException e) {
            e.printStackTrace();
            //throw new RuntimeException(e);
        }

        // Trying to convert the size constraints to duration constraints,
        // because they are super easy to check.
        // This is really naive & probably not accurate, but...
        int bitRate = 0;
        for (MediaEncoder encoder : mEncoders) {
            bitRate += encoder.getEncodedBitRate();
        }
        int byteRate = bitRate / 8;
        long sizeMaxDurationUs = (maxSize / byteRate) * 1000L * 1000L;
        long maxDurationUs = maxDuration * 1000L;
        long finalMaxDurationUs = Long.MAX_VALUE;
        if (maxSize > 0 && maxDuration > 0) {
            mPossibleEndReason = sizeMaxDurationUs < maxDurationUs ? END_BY_MAX_SIZE
                    : END_BY_MAX_DURATION;
            finalMaxDurationUs = Math.min(sizeMaxDurationUs, maxDurationUs);
        } else if (maxSize > 0) {
            mPossibleEndReason = END_BY_MAX_SIZE;
            finalMaxDurationUs = sizeMaxDurationUs;
        } else if (maxDuration > 0) {
            mPossibleEndReason = END_BY_MAX_DURATION;
            finalMaxDurationUs = maxDurationUs;
        }
        //CameraLog.getInstance().w("Computed a max duration of", (finalMaxDurationUs / 1000000F));
        for (MediaEncoder encoder : mEncoders) {
            encoder.prepare(mController, finalMaxDurationUs);
        }

        if (!isOnlyRec) {
            //TODO: Setup srs muxer
            srsFlvMuxer.setIsStereo(true);
            srsFlvMuxer.setSampleRate(44100);
            srsFlvMuxer.setVideoResolution(videoEncoder.mConfig.width, videoEncoder.mConfig.height, videoEncoder.mConfig.frameRate);
            //CameraLog.getInstance().i("@@@@ Test RTMP Url: "+rtmpUrl);
            srsFlvMuxer.start(rtmpUrl);
            isSsrsFlvMuxerConnected = true;
            CameraLog.getInstance().i("Test SrsFlvMuxer Settings done");
        }
    }

    public boolean isInternetIsConnected(Context context) {
        CameraLog.getInstance().d("TestYT isInternetIsConnected----> ");
        initialTotalUploadBytes = 0L;
        isNetConnected = false;
        isWifi = false;
        isMobile = false;

        final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo activeNetwork = cm.getActiveNetworkInfo();

        if (activeNetwork != null) { // connected to the internet
            if (activeNetwork.getType() == ConnectivityManager.TYPE_WIFI) {
                // CameraLog.getInstance().d("TestYT wifi data initialTotalUploadBytes = 0L" + initialTotalUploadBytes);
                isNetConnected = true;
                isWifi = true;
                isMobile = false;
                isEthernet = false;
            } else if (activeNetwork.getType() == ConnectivityManager.TYPE_MOBILE) {
                // CameraLog.getInstance().d("TestYT mobile data initialTotalUploadBytes = 0L" + initialTotalUploadBytes);
                // connected to the mobile provider's data plan
                isNetConnected = true;
                isMobile = true;
                isWifi = false;
                isEthernet = false;
            } else if (activeNetwork.getType() == ConnectivityManager.TYPE_ETHERNET) {
                isNetConnected = true;
                isEthernet = true;
                isWifi = false;
                isMobile = false;
            }
        } else {
            // not connected to the internet
            CameraLog.getInstance().d("TestYT No connected to the internet! Need to try again!!");
            isNetConnected = false;
        }
        if (isNetConnected && isMobile) {
            initialTotalUploadBytes = TrafficStats.getMobileTxBytes();
            CameraLog.getInstance().d("TestYT isMobile data initialTotalUploadBytes " + initialTotalUploadBytes);
            Analytics.trackEvent("TestYT isMobile data initialTotalUploadBytes " + initialTotalUploadBytes);
        } else if (isNetConnected && (isWifi || isEthernet)) {
            initialTotalUploadBytes = TrafficStats.getTotalTxBytes() - TrafficStats.getMobileTxBytes();
            CameraLog.getInstance().d("TestYT isWifi data initialTotalUploadBytes " + initialTotalUploadBytes);
            Analytics.trackEvent("TestYT isWifi data initialTotalUploadBytes " + initialTotalUploadBytes);
        }
        return isNetConnected;
    }

    /**
     * Asks encoders to start (each one on its own track).
     */
    public final void start() {
        CameraLog.getInstance().i("TestYT Passing event to encoders:" + "START");
        if (mStatsListener != null)
            mStatsListener.isEncoderStarted(true);
        for (MediaEncoder encoder : mEncoders) {
            encoder.start();
        }
    }

    /**
     * Notifies encoders of some event with the given payload.
     * Can be used for example to notify the video encoder of new frame available.
     *
     * @param event an event string
     * @param data  an event payload
     */
    @SuppressWarnings("SameParameterValue")
    public final void notify(final String event, final Object data) {
        //CameraLog.getInstance().v("Passing event to encoders:", event);
        for (MediaEncoder encoder : mEncoders) {
            encoder.notify(event, data);
        }
    }

    /**
     * Asks encoders to stop. This is not sync, of course we will ask for encoders
     * to call {@link Controller#notifyStopped(int)} before actually stop the muxer.
     * When all encoders request a release, {@link #end()} is called to do cleanup
     * and notify the listener.
     */
    public final void stop() {
        CameraLog.getInstance().i("TestYT Passing event to encoders - STOP");
        for (MediaEncoder encoder : mEncoders) {
            encoder.stop();
        }
        if (mListener != null) {
            mListener.onEncodingStop();
        }
        if (!isOnlyRec) {
            isEncoderStoped = true;
            srsFlvMuxer.stop();

            if (mStatsListener != null) {
                mStatsListener.isEncoderStarted(false);
                mStatsListener.onDisconnectRtmp();
            }
            CameraLog.getInstance().i("@@@ TestYT srsFlvMuxer.stop() - STOP");
        }
    }

    /**
     * Called after all encoders have requested a release using
     * {@link Controller#notifyStopped(int)}. At this point we will do cleanup and notify
     * the listener.
     */
    private void end() {
        CameraLog.getInstance().i("TestYT Passing event to encoders - error");

        //CameraLog.getInstance().i("end:", "Releasing muxer after all encoders have been released.");
        Exception error = null;
        if (mMediaMuxer != null) {
            // stop() throws an exception if you haven't fed it any data.
            // But also in other occasions. So this is a signal that something
            // went wrong, and we propagate that to the listener.
            try {
                mMediaMuxer.stop();
            } catch (Exception e) {
                error = e;
            }
            try {
                mMediaMuxer.release();
            } catch (Exception e) {
                if (error == null) error = e;
            }
            mMediaMuxer = null;
        }
        CameraLog.getInstance().w("end:" + "Dispatching end to listener - reason:" + mEndReason + "error:" + error);
        if (mListener != null) {
            mListener.onEncodingEnd(mEndReason, error);
            mListener = null;
        }
        if (mStatsListener != null) {
            mStatsListener.isEncoderStarted(false);
        }
        mEndReason = END_BY_USER;
        mStartedEncodersCount = 0;
        mStoppedEncodersCount = 0;
        mMediaMuxerStarted = false;
        mControllerThread.destroy();
    }

    /**
     * Returns the current video encoder.
     *
     * @return the current video encoder
     */
    @NonNull
    public VideoMediaEncoder getVideoEncoder() {
        return (VideoMediaEncoder) mEncoders.get(0);
    }

    /**
     * Returns the current audio encoder.
     *
     * @return the current audio encoder
     */
    @SuppressWarnings("unused")
    @Nullable
    public AudioMediaEncoder getAudioEncoder() {
        if (mEncoders.size() > 1) {
            return (AudioMediaEncoder) mEncoders.get(1);
        } else {
            return null;
        }
    }


    /**
     * A handle for {@link MediaEncoder}s to pass information to this engine.
     * All methods here can be called for multiple threads.
     */
    @SuppressWarnings("WeakerAccess")
    public class Controller {
        String video = "track", audio = "track";


        /**
         * Request that the muxer should start. This is not guaranteed to be executed:
         * we wait for all encoders to call this method, and only then, start the muxer.
         *
         * @param format the media format
         * @return the encoder track index
         */
        public int notifyStarted(@NonNull MediaFormat format) {
            synchronized (mControllerLock) {
                if (mMediaMuxerStarted) {
                    throw new IllegalStateException("Trying to start but muxer started already");
                }

                int track = mMediaMuxer.addTrack(format);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime.startsWith("video/")) {
                    CameraLog.getInstance().d("habi onNoAudioConnection ");
                    video = "video";
                    vtrack = track;
                    //Preparing Sps & Pps
                    srsFlvMuxer.setSpsPPs(format.getByteBuffer("csd-0"), format.getByteBuffer("csd-1"));
                    ByteBuffer sps = format.getByteBuffer("csd-0");
                    ByteBuffer pps = format.getByteBuffer("csd-1");
                    //final ByteBuffer frameBuffer;
                    //MediaCodec.BufferInfo mInfo = new MediaCodec.BufferInfo();
                    //mInfo = new MediaCodec.BufferInfo();
                    frameBuffer = ByteBuffer.allocate(sps.limit() + pps.limit());
                    frameBuffer.put(sps);
                    frameBuffer.put(pps);
                    mInfo.size = frameBuffer.limit();
                    //Sending SPS-PPS Video Frame
                    srsFlvMuxer.sendVideo(frameBuffer, mInfo);
                    //CameraLog.getInstance().e("Test2 INFO_OUTPUT_FORMAT_CHANGED:vtrack :"+vtrack+ " PPs "+pps+" Sps "+sps);

                } else if (mime.startsWith("audio/")) {
                    CameraLog.getInstance().d("habi onNoAudioConnection ");

                    audio = "audio";
                    atrack = track;
                    //CameraLog.getInstance().e("Test2 INFO_OUTPUT_FORMAT_CHANGED:  igonored for Audio: " + atrack);
                }


                /*CameraLog.getInstance().i("Test notifyStarted:", "Assigned track", track, "to format",
                        format.getString(MediaFormat.KEY_MIME));*/
                if (++mStartedEncodersCount == mEncoders.size()) {
                    /*CameraLog.getInstance().w("notifyStarted:", "All encoders have started.",
                            "Starting muxer and dispatching onEncodingStart().");*/

                    // Go out of this thread since it might be very important for the
                    // encoders and we don't want to perform expensive operations here.
                    mControllerThread.run(new Runnable() {
                        @Override
                        public void run() {
                            mMediaMuxer.start();
                            mMediaMuxerStarted = true;
                            if (mListener != null) {
                                mListener.onEncodingStart();
                            }
                        }
                    });
                }
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (audio.equals("audio") && video.equals("video")) {
                            CameraLog.getInstance().d("Test2 video audio connected ");

                            CameraLog.getInstance().d("habi onNoAudioConnection ");
                        } else if (!audio.equals("audio")) {
                            CameraLog.getInstance().d("Test2 No audio connected ");
//                            srsFlvMuxer.stop();
                            CameraLog.getInstance().d("habi onNoAudioConnection ");
                            if (mStatsListener != null) {
                                CameraLog.getInstance().d("habi onNoAudioConnection ");
                                mStatsListener.onNoAudioConnection();
                            }
//                            stop();
                        }
                    }
                }, 1500);


                return track;
            }
        }

        /**
         * Whether the muxer is started. MediaEncoders are required to avoid
         * calling {@link #write(OutputBufferPool, OutputBuffer)} until this method returns true.
         *
         * @return true if muxer was started
         */
        public boolean isStarted() {
            //synchronized (mControllerLock) { // Commented unnecessary synchronization blocks - Sreeni
            return mMediaMuxerStarted;
            //}
        }

        @SuppressLint("UseSparseArrays")
        //private Map<Integer, Integer> mDebugCount = new HashMap<>();

        /*
         * Writes the given data to the muxer. Should be called after {@link #isStarted()}
         * returns true. Note: this seems to be thread safe, no lock.
         * <p>
         * TODO: Skip first frames from encoder A when encoder B reported a firstTimeMillis
         * time that is significantly later. This can happen even if we wait for both to start,
         * because {@link MediaEncoder#notifyFirstFrameMillis(long)} can be called while the
         * muxer is still closed.
         * <p>
         * The firstFrameMillis still has a value in computing the absolute times, but it is meant
         * to be the time of the first frame read, not necessarily a frame that will be written.
         * <p>
         * This controller should coordinate between firstFrameMillis and skip frames that have
         * large differences.
         *
         * @param pool   pool
         * @param buffer buffer
         */
        public void write(@NonNull OutputBufferPool pool, @NonNull OutputBuffer buffer) {
/*            if (DEBUG_PERFORMANCE) {
                // When AUDIO = mono, this is called about twice the time. (200 vs 100 for 5 sec).
                Integer count = mDebugCount.get(buffer.trackIndex);
                mDebugCount.put(buffer.trackIndex, count == null ? 1 : ++count);
                Calendar calendar = Calendar.getInstance();
                calendar.setTimeInMillis(buffer.info.presentationTimeUs / 1000);
*//*                CameraLog.getInstance().w("write:", "Test 1 Writing into muxer -",
                                "track:", buffer.trackIndex,
                        "presentation:", buffer.info.presentationTimeUs,
                        "readable:", calendar.get(Calendar.SECOND) + ":"
                                + calendar.get(Calendar.MILLISECOND),
                        "count:", count);*//*
            }         CameraLog.getInstance().w("write:", "Test 2 Writing into muxer -",
            else {
*//*                    "track:", buffer.trackIndex,
                        "presentation:", buffer.info.presentationTimeUs);*//*
            }*/
            //CameraLog.getInstance().i("write() isRec: "+isOnlyRec+",isStreamOnly: "+isOnlyStream);

            if (mLastPresentationTimeUs == -1)
                mLastPresentationTimeUs = buffer.info.presentationTimeUs;

            if (mSegmentDurationUsec > 0 && (buffer.info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) > 0 &&
                    buffer.info.presentationTimeUs - mLastPresentationTimeUs >= mSegmentDurationUsec) {

                synchronized (this) {
                    mMediaMuxerStarted = false;
                    mLastPresentationTimeUs = buffer.info.presentationTimeUs;

                    mMediaMuxer.stop();
                    mMediaMuxer.release();
                    mMediaMuxer = null;

                    try {
                        String newMuxerPath = getNextOutputFileName(mOutputFile);
                        Log.e("newMuxerPath", newMuxerPath);
                        mMediaMuxer = new MediaMuxer(newMuxerPath,
                                OutputFormat.MUXER_OUTPUT_MPEG_4);
                    } catch (IOException e) {
                        throw new RuntimeException("Can not create new muxer", e);
                    }
                    vtrack = mMediaMuxer.addTrack(getVideoEncoder().mMediaCodec.getOutputFormat());
                    atrack = mMediaMuxer.addTrack(getAudioEncoder().mMediaCodec.getOutputFormat());
                    mMediaMuxer.start();
                    mMediaMuxerStarted = true;
                }
            }

            if (isOnlyRec && mMediaMuxer != null && mMediaMuxerStarted) {
                mMediaMuxer.writeSampleData(buffer.trackIndex, buffer.data, buffer.info);
            } else {
                if (!isOnlyStream && mMediaMuxer != null && mMediaMuxerStarted) {
                    mMediaMuxer.writeSampleData(buffer.trackIndex, buffer.data, buffer.info);
                }
                //CameraLog.getInstance().i("usb streamwithrecord option buffer.trackIndex: "+buffer.trackIndex);
                if (isSsrsFlvMuxerConnected) {
                    if (buffer.trackIndex == atrack) {
                        //buffer.info.presentationTimeUs = System.nanoTime() / 1000 - presentTimeUs;
                        srsFlvMuxer.sendAudio(buffer.data, buffer.info);
                    } else if (buffer.trackIndex == vtrack) {
                        //buffer.info.presentationTimeUs = System.nanoTime() / 1000 - presentTimeUs;
                        if (isSsrsFlvMuxerRestarted) {
                            CameraLog.getInstance().w("usb TestYT1 write SPSnPPS frame");
                            // buffer.info.size = frameBuffer.limit();
                            srsFlvMuxer.sendVideo(frameBuffer, mInfo);
                            isSsrsFlvMuxerRestarted = false;
                        } else
                            srsFlvMuxer.sendVideo(buffer.data, buffer.info);
                    }
                }
            }
            pool.recycle(buffer);
        }

        /**
         * Requests that the engine stops. This is not executed until all encoders call
         * this method, so it is a kind of soft request, just like
         * {@link #notifyStarted(MediaFormat)}. To be used when maxLength / maxSize constraints
         * are reached, for example.
         * When this succeeds, {@link MediaEncoder#stop()} is called.
         *
         * @param track track
         */
        public void requestStop(int track) {
            synchronized (mControllerLock) {
                //CameraLog.getInstance().w("requestStop:", "Called for track", track);
                if (--mStartedEncodersCount == 0) {
                    /*CameraLog.getInstance().w("requestStop:", "All encoders have requested a stop.",
                            "Stopping them.");*/
                    mEndReason = mPossibleEndReason;
                    // Go out of this thread since it might be very important for the
                    // encoders and we don't want to perform expensive operations here.
                    mControllerThread.run(new Runnable() {
                        @Override
                        public void run() {
                            stop();
                        }
                    });
                }
            }
        }

        /**
         * Notifies that the encoder was stopped. After this is called by all encoders,
         * we will actually stop the muxer.
         *
         * @param track track
         */
        public void notifyStopped(int track) {
            synchronized (mControllerLock) {
                //CameraLog.getInstance().w("notifyStopped:", "Called for track", track);
                if (++mStoppedEncodersCount == mEncoders.size()) {
                    /*CameraLog.getInstance().w("requestStop:", "All encoders have been stopped.",
                            "Stopping the muxer.");*/
                    // Go out of this thread since it might be very important for the
                    // encoders and we don't want to perform expensive operations here.
                    mControllerThread.run(new Runnable() {
                        @Override
                        public void run() {
                            end();
                        }
                    });
                }
            }
        }
    }

    /**
     * Returns sequential new filename if segmentDuration be grater than 0
     */
    public String getNextOutputFileName(File OutputFile) {
        if (mSegmentDurationUsec > 0) {
            String ext = "";
            String fileName = OutputFile.getName();
            int extIndex = fileName.lastIndexOf('.');
            if (extIndex > 0) {
                ext = fileName.substring(extIndex);
            }
            int nameIndex = fileName.lastIndexOf('_');
            if (nameIndex > 0) {
                fileName = fileName.substring(0, extIndex - 2);
            }

            Log.e("mSegmentIndex",mSegmentIndex+"");
            File file = new File(OutputFile.getParent(), fileName + "_" + mSegmentIndex++ + ext);
            file.setReadable(true);
            mOutputFile = file;
            return file.toString();
        } else {
            mOutputFile = OutputFile;
            return OutputFile.toString();
        }

    }

    public static int getSegmentIndex() {
        return mSegmentIndex++;// increment
    }

    public static void resetSegmentIndex() {
         mSegmentIndex =2;// reset
    }

    private void setVideoDuration(int videosize) {

        switch (videosize) {
            case 15:
                segmentDurationMin = videosize * 60;
                break;
            case 30:
                segmentDurationMin = videosize * 60;
                break;
            case 60:
                segmentDurationMin = videosize * 60;
                break;
            case 120:
                segmentDurationMin = videosize * 60;
                break;
            default:
                segmentDurationMin = 15 * 60;
        }
    }
}
