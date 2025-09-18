package com.otaliastudios.cameraview.video;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.opengl.EGL14;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.microsoft.appcenter.crashes.Crashes;
import com.otaliastudios.cameraview.CameraLog;
import com.otaliastudios.cameraview.PreferenceUtil;
import com.otaliastudios.cameraview.StatsListener;
import com.otaliastudios.cameraview.VideoResult;
import com.otaliastudios.cameraview.engine.CameraEngine;
import com.otaliastudios.cameraview.engine.IPCameraEngine;
import com.otaliastudios.cameraview.engine.UsbCameraEngine;
import com.otaliastudios.cameraview.filter.Filter;
import com.otaliastudios.cameraview.internal.DeviceEncoders;
import com.otaliastudios.cameraview.overlay.Overlay;
import com.otaliastudios.cameraview.overlay.OverlayDrawer;
import com.otaliastudios.cameraview.preview.RendererCameraPreview;
import com.otaliastudios.cameraview.preview.RendererFrameCallback;
import com.otaliastudios.cameraview.preview.RendererThread;
import com.otaliastudios.cameraview.size.Size;
import com.otaliastudios.cameraview.video.encoding.AudioConfig;
import com.otaliastudios.cameraview.video.encoding.AudioMediaEncoder;
import com.otaliastudios.cameraview.video.encoding.EncoderThread;
import com.otaliastudios.cameraview.video.encoding.MediaEncoderEngine;
import com.otaliastudios.cameraview.video.encoding.TextureConfig;
import com.otaliastudios.cameraview.video.encoding.TextureMediaEncoder;

import java.util.HashMap;
import java.util.Map;

/**
 * A {@link VideoRecorder} that uses {@link android.media.MediaCodec} APIs.
 */
@RequiresApi(api = Build.VERSION_CODES.JELLY_BEAN_MR2)
public class SnapshotVideoRecorder extends VideoRecorder implements RendererFrameCallback,
        MediaEncoderEngine.Listener {

    private static final String TAG = SnapshotVideoRecorder.class.getSimpleName();

    //private static final int DEFAULT_VIDEO_FRAMERATE = 30;
    private static final int DEFAULT_AUDIO_BITRATE = 64000;

    private static final int STATE_RECORDING = 0;
    private static final int STATE_NOT_RECORDING = 1;
    private static final int STATE_PAUSING = 2;
    private StatsListener mStatsListener;

    private MediaEncoderEngine mEncoderEngine;
    private final Object mEncoderEngineLock = new Object();
    private RendererCameraPreview mPreview;

    private int mCurrentState = STATE_NOT_RECORDING;
    private int mDesiredState = STATE_NOT_RECORDING;

    private Overlay mOverlay;
    private OverlayDrawer mOverlayDrawer;
    private boolean mHasOverlay;
    private boolean mIsFristFrame = false;
    private boolean mReDrawFrame = false;
    private final Context mContext;

    @SuppressWarnings("WeakerAccess")
    protected MediaRecorder mMediaRecorder;

    public SnapshotVideoRecorder(@NonNull CameraEngine engine, Context context,
                                 @NonNull RendererCameraPreview preview,
                                 @Nullable Overlay overlay, StatsListener statsListener) {
        super(engine);
        mContext = context;
        mStatsListener = statsListener;
        mPreview = preview;
        mOverlay = overlay;
        mHasOverlay = overlay != null;//Snapshot always requires but controlling thru other parameters
        // && overlay.drawsOn(Overlay.Target.VIDEO_SNAPSHOT);
    }

    //UVC Camera
    public SnapshotVideoRecorder(UsbCameraEngine usbCameraEngine, Context context,
                                 RendererCameraPreview preview,StatsListener statsListener) {
        super(usbCameraEngine);
        mContext = context;
        mStatsListener = statsListener;
        mPreview = preview;
//        CameraLog.getInstance().i("usb SnapshotVideoRecorder with usbCameraEngine: "+usbCameraEngine);
    }

    //IP Camera
    public SnapshotVideoRecorder(IPCameraEngine ipCameraEngine, Context context,
                                 RendererCameraPreview preview,StatsListener statsListener) {
        super(ipCameraEngine);
        mContext = context;
        mStatsListener = statsListener;
        mPreview = preview;
        CameraLog.getInstance().i("rtsp SnapshotVideoRecorder with ipCameraEngine: " + ipCameraEngine);
    }

    @Override
    protected void onStart() {
        mPreview.addRendererFrameCallback(this);
        mDesiredState = STATE_RECORDING;
        dispatchVideoRecordingStart();
    }

    // Can be called different threads
    @Override
    protected void onStop(boolean isCameraShutdown) {
        CameraLog.getInstance().i("stop:"+ "onStop isCameraShutdown: "+isCameraShutdown);
        if (isCameraShutdown) {
            // The renderer callback might never be called. From my tests, it's not,
            // so we can't wait for that callback to stop the encoder engine.
            //CameraLog.getInstance().i("Stopping the encoder engine from isCameraShutdown.");
            mDesiredState = STATE_NOT_RECORDING;
            mCurrentState = STATE_NOT_RECORDING;
            synchronized (mEncoderEngineLock) {
                if (mEncoderEngine != null) {
                    mEncoderEngine.stop();
                    mEncoderEngine = null;
                }
            }
        } else {
            mDesiredState = STATE_NOT_RECORDING;
        }
    }

    private int newVideoBitRate(@NonNull Size size, int fpsValue) { //, boolean isRecord
        int min;
    /*int max = 0;
    int mid = 0;*/
        if (fpsValue == 60) {
            if (size.getWidth() == 1920) {
                min = 4500 * 1024;
                //max = 9000 * 1024;
            } else {
                min = 2250 * 1024;
                //max = 6000 * 1024;
            }
        } else {
            switch (size.getWidth()) {
                case 1920:
                case 1280:
                    min = 1500 * 1024;
                    //max = 6000 * 1024;
                    break;
                //max = 4000 * 1024;
                case 854:
                    min = 500 * 1024;
                    //max = 2000 * 1024;
                    break;
                default:
                    min = 400 * 1024;
                    //max = 1000 * 1024;
                    break;
            }
        }
        return min;
    }

    @RendererThread
    @Override
    public void onRendererTextureCreated(int textureId) {
        if (!PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "usb_camera")
             && !PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "ip_camera")) {
            //CameraLog.getInstance().i("usb Test: onRendererTextureCreated Width: " + mResult.previewSize.getWidth() + " height: " + mResult.previewSize.getHeight());
            if (mHasOverlay) {
                mOverlayDrawer = new OverlayDrawer(mOverlay, mResult.previewSize);
            }
        }
    }

    @RendererThread
    @Override
    public void onRendererFilterChanged(@NonNull Filter filter) {
        Filter mCurrentFilter = filter.copy();
        mCurrentFilter.setSize(mResult.size.getWidth(), mResult.size.getHeight());
        //synchronized (mEncoderEngineLock) { // Commented unnecessary synchronization blocks - Sreeni
        if (mEncoderEngine != null) {
            mEncoderEngine.notify(TextureMediaEncoder.FILTER_EVENT, mCurrentFilter);
        }
        //}
    }

    @RendererThread
    @Override
    public void onRendererFrame(@NonNull SurfaceTexture surfaceTexture, int rotation, float scaleX, float scaleY, int textureid, int glTextureID, int glTextureID2, int adsTexID, int hdmiTexID, boolean isAdPlaying, boolean camSwitchWhileStream) {

//        CameraLog.getInstance().i("usb Test onRendererFrame surfaceTexture: "+surfaceTexture.toString());
        CameraLog.getInstance().i("$$$$ usb redraw int textureid, int glTextureID: "+textureid+ " "+glTextureID + " "+ glTextureID2+ " "+hdmiTexID+ " "+adsTexID);



        if (mCurrentState == STATE_NOT_RECORDING && mDesiredState == STATE_RECORDING) {
            CameraLog.getInstance().i("Starting the encoder engine.");

            // Set default options
            //if (mResult.videoFrameRate <= 0) mResult.videoFrameRate = DEFAULT_VIDEO_FRAMERATE;
            /*if (mResult.videoBitRate <= 0) mResult.videoBitRate
                    = estimateVideoBitRate(mResult.size, mResult.videoFrameRate);*/
            //mResult.videoBitRate = calculateVideoBitRate(mResult.size, mResult.videoFrameRate, mResult.motion);
            //In recording mode, picking user specified bitrate, else calculating the new bitrate based on resolution
            if (!mResult.isRec)
                mResult.videoBitRate = newVideoBitRate(mResult.size, mResult.videoFrameRate); //, mResult.isRec
            CameraLog.getInstance().i("usb Test onRendererFrame Video bitrate: "+mResult.videoBitRate);
            if (mResult.audioBitRate <= 0) mResult.audioBitRate = DEFAULT_AUDIO_BITRATE;
            CameraLog.getInstance().i("usb Test onRendererFrame audio bitrate: "+mResult.audioBitRate);
            // Define mime types
            String videoType = "";
            CameraLog.getInstance().i("usb Test mResult.videoCodec: "+mResult.videoCodec);
            switch (mResult.videoCodec) {
                case H_263:
                    videoType = MediaFormat.MIMETYPE_VIDEO_H263;
                    break;  //"video/3gpp";
                case H_264:
                case DEVICE_DEFAULT:
                    videoType = MediaFormat.MIMETYPE_VIDEO_AVC;
                    break;   //"video/avc"
            }
            //videoType = "video/x-vnd.on2.vp8"; //Bharati
            String audioType = "audio/mp4a-latm";
            //String audioType = "audio/vorbis"; //Bharati
            TextureConfig videoConfig = new TextureConfig();
            AudioConfig audioConfig = new AudioConfig();

            // See if we have audio
            int audioChannels;
            /*if (mResult.audio == Audio.ON) {
                audioChannels = audioConfig.channels;
            } else if (mResult.audio == Audio.MONO) {
                audioChannels = 1;
            } else if (mResult.audio == Audio.STEREO) {
                audioChannels = 2;
            }*/
            audioChannels = 2; //Bharati
            //boolean hasAudio = audioChannels > 0;
            boolean hasAudio = true; //making true because hardcoded value

            // Check the availability of values
            Size newVideoSize = null;
            int newVideoBitRate = 0;
            int newAudioBitRate = 0;
            int newVideoFrameRate = 0;
            int videoEncoderOffset = 0;
            int audioEncoderOffset = 0;
            boolean encodersFound = false;
            DeviceEncoders deviceEncoders = null;
            while (!encodersFound) {
                /*CameraLog.getInstance().i("Checking DeviceEncoders...",
                        "videoOffset:", videoEncoderOffset,
                        "audioOffset:", audioEncoderOffset);*/
                try {
                    deviceEncoders = new DeviceEncoders(DeviceEncoders.MODE_RESPECT_ORDER,
                            videoType, audioType, videoEncoderOffset, audioEncoderOffset);
                } catch (RuntimeException e) {
                    CameraLog.getInstance().w("Could not respect encoders parameters."+
                            "Going on again without checking encoders, possibly failing.");
                    newVideoSize = mResult.size;
                   // newVideoBitRate = mResult.videoBitRate;
                    newVideoFrameRate = mResult.videoFrameRate;
                    newAudioBitRate = mResult.audioBitRate;
                    Crashes.trackError(e);
                    break;
                }
                deviceEncoders = new DeviceEncoders(DeviceEncoders.MODE_PREFER_HARDWARE,
                        videoType, audioType, videoEncoderOffset, audioEncoderOffset);
                try {
                    newVideoSize = deviceEncoders.getSupportedVideoSize(mResult.size);
                   // newVideoBitRate = deviceEncoders.getSupportedVideoBitRate(mResult.videoBitRate);
                    newVideoFrameRate = deviceEncoders.getSupportedVideoFrameRate(newVideoSize,
                            mResult.videoFrameRate);
                    //CameraLog.getInstance().i(TAG, "Test newVideoBitRate: "+newVideoBitRate+", newVideoFrameRate: "+newVideoFrameRate);
                    deviceEncoders.tryConfigureVideo(videoType, newVideoSize, newVideoFrameRate,
                            mResult.videoBitRate);
                    if (hasAudio) {
                        newAudioBitRate = deviceEncoders
                                .getSupportedAudioBitRate(mResult.audioBitRate);
                        deviceEncoders.tryConfigureAudio(audioType, newAudioBitRate,
                                audioConfig.samplingFrequency, audioChannels);
                    }
                    encodersFound = true;
                } catch (final DeviceEncoders.VideoException videoException) {
                    CameraLog.getInstance().e("Got VideoException:" + videoException.getMessage());
                    videoEncoderOffset++;
                    Map<String, String> properties = new HashMap<String, String>() {{
                        put(TAG, "Got VideoException: " + videoException.getMessage());
                    }};
                    Crashes.trackError(videoException, properties, null);
                } catch (DeviceEncoders.AudioException audioException) {
                    CameraLog.getInstance().e(audioException.getMessage());
                    audioEncoderOffset++;
                }
            }
            mResult.size = newVideoSize;
            //mResult.videoBitRate = newVideoBitRate;
            mResult.audioBitRate = newAudioBitRate;
            //mResult.videoFrameRate = newVideoFrameRate; //Commented this because we are getting different fps than user selected

            // Video
            //CameraLog.getInstance().i("Test: Starting the encoder engine.");
            videoConfig.width = mResult.size.getWidth();
            videoConfig.height = mResult.size.getHeight();
            CameraLog.getInstance().i("usb Test: Starting the encoder engine Width: " + videoConfig.width + " height: " + videoConfig.height);
            videoConfig.bitRate = mResult.videoBitRate;
            CameraLog.getInstance().i("usb Test: videoConfig.videoBitRate: " + videoConfig.bitRate);
            videoConfig.frameRate = mResult.videoFrameRate;
            CameraLog.getInstance().i("usb Test: videoConfig.frameRate: " + videoConfig.frameRate);
            videoConfig.rotation = rotation + mResult.rotation;
            videoConfig.mimeType = videoType;
            assert deviceEncoders != null;
            videoConfig.encoder = deviceEncoders.getVideoEncoder();
//            videoConfig.textureId = textureid;
            videoConfig.glUsbTextureId = glTextureID;
            videoConfig.glLogoTextureId = glTextureID2;
            videoConfig.textureId = textureid;
            videoConfig.adsTextureId = adsTexID;
            videoConfig.mUsbtextureId = hdmiTexID;


            videoConfig.bFrontCam = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "phone_front_camera", false);
            CameraLog.getInstance().i("usb Test scaleX: " + scaleX + " scaleY:" + scaleY);
            videoConfig.scaleX = scaleX;
            videoConfig.scaleY = scaleY;
            //videoConfig.bFrontCam = (mResult.facing == Facing.FRONT) ? true : false;
            // Get egl context from the RendererThread, which is the one in which we have created
            // the textureId and the overlayTextureId, managed by the GlSurfaceView.
            // Next operations can then be performed on different threads using this handle.
            videoConfig.eglContext = EGL14.eglGetCurrentContext();
            if (mHasOverlay) {
                videoConfig.overlayTarget = Overlay.Target.VIDEO_SNAPSHOT;
                videoConfig.overlayDrawer = mOverlayDrawer;
                videoConfig.overlayRotation = mResult.rotation;
                // ^ no "rotation" here! Overlays are already in VIEW ref.
            }

            TextureMediaEncoder videoEncoder = new TextureMediaEncoder(mResult.context, videoConfig);

            // Adjustment
            mResult.rotation = 0; // We will rotate the result instead.
            //mCurrentFilter.setSize(mResult.size.getWidth(), mResult.size.getWidth());

            // Audio
            AudioMediaEncoder audioEncoder = null;
            if (hasAudio) {
                audioConfig.bitRate = mResult.audioBitRate;
                audioConfig.audioSource = mResult.audioSource;
                audioConfig.channels = audioChannels;
                //CameraLog.getInstance().i("Test: audioConfig.channels: ",audioConfig.channels);
                audioConfig.encoder = deviceEncoders.getAudioEncoder();
                audioEncoder = new AudioMediaEncoder(audioConfig, mResult.audioSource);
            }
            CameraLog.getInstance().i("Test mResults videoBitRate: "+mResult.videoBitRate+", audioBitrate: "+mResult.audioBitRate+
                    ", videoFrameRate: "+mResult.videoFrameRate+ ", videoCodec: "+mResult.videoCodec+", audio: "+mResult.audio+
                    ", previewSize: "+mResult.previewSize+", size: "+mResult.size+", audioConfig.encoder: "+audioConfig.encoder+
                    ", videoConfig.encoder: "+videoConfig.encoder+", audioChannels: "+audioChannels);
            // Engine
            synchronized (mEncoderEngineLock) {
                mEncoderEngine = new MediaEncoderEngine(mResult.file,
                        videoEncoder,
                        audioEncoder,
                        mResult.maxDuration,
                        mResult.maxSize,
                        mResult.rtmpUrl,
                        mResult.context,
                        mResult.isStreamOnly,
                        mResult.isRec,
                        SnapshotVideoRecorder.this,mStatsListener);
                //mEncoderEngine.notify(TextureMediaEncoder.FILTER_EVENT, mCurrentFilter);
                mEncoderEngine.start();
            }
            mCurrentState = STATE_RECORDING;
        }

        if (mCurrentState == STATE_RECORDING) {
            //CameraLog.getInstance().i("usb scheduling frame.");
            if (mEncoderEngine != null) { // Can be null on teardown.
                //CameraLog.getInstance().i("dispatching frame.");
                TextureMediaEncoder textureEncoder;
                // = (TextureMediaEncoder) mEncoderEngine.getVideoEncoder();
                TextureMediaEncoder.Frame frame;
                synchronized (mEncoderEngineLock) {
                    // if (mEncoderEngine != null) { // Can be null on teardown.
                    //CameraLog.getInstance().i("dispatching frame.");
                    textureEncoder = (TextureMediaEncoder) mEncoderEngine.getVideoEncoder();
                    frame = textureEncoder.acquireFrame();

                    if(!mReDrawFrame && isAdPlaying && adsTexID > 0){
                        CameraLog.getInstance().d("habeeb cammy snapshot redraw"+adsTexID);
                        textureEncoder.reDraw(hdmiTexID,adsTexID);
                        mReDrawFrame = true;
                    }
                   /* if(camSwitchWhileStream && hdmiTexID > 0) {
                        textureEncoder.reDraw(hdmiTexID);
                    }*/
                    frame.timestampNanos = surfaceTexture.getTimestamp();
                    // NOTE: this is an approximation but it seems to work:
                    //frame.timestampMillis = System.currentTimeMillis();
                    if (!mIsFristFrame) {
                        frame.timestampMillis = System.nanoTime() / 1000000;
                        mIsFristFrame = true;
                    }
                    surfaceTexture.getTransformMatrix(frame.transform);
                    mEncoderEngine.notify(TextureMediaEncoder.FRAME_EVENT, frame);
                }
            }
        }

        if (mCurrentState == STATE_RECORDING && mDesiredState == STATE_NOT_RECORDING) {
            CameraLog.getInstance().i("Stopping the encoder engine.");
            mCurrentState = STATE_NOT_RECORDING;
            synchronized (mEncoderEngineLock) {
                if (mEncoderEngine != null) {
                    mEncoderEngine.stop();
                    mEncoderEngine = null;
                }
            }
        }
    }

    @Override
    public void onEncodingStart() {
        // This would be the most correct place to call dispatchVideoRecordingStart. However,
        // after this we'll post the call on the UI thread which can take some time. To compensate
        // this, we call dispatchVideoRecordingStart() a bit earlier in this class (onStart()).
    }

    @Override
    public void onEncodingStop() {
        dispatchVideoRecordingEnd();
    }

    @EncoderThread
    @Override
    public void onEncodingEnd(int stopReason, @Nullable Exception e) {
        // If something failed, undo the result, since this is the mechanism
        // to notify Camera1Engine about this.
        if (e != null) {
            //CameraLog.getInstance().e("Error onEncodingEnd", e);
            mResult = null;
            mError = e;
        } else {
            if (stopReason == MediaEncoderEngine.END_BY_MAX_DURATION) {
                //CameraLog.getInstance().i("onEncodingEnd because of max duration.");
                mResult.endReason = VideoResult.REASON_MAX_DURATION_REACHED;
            } else if (stopReason == MediaEncoderEngine.END_BY_MAX_SIZE) {
                //CameraLog.getInstance().i("onEncodingEnd because of max size.");
                mResult.endReason = VideoResult.REASON_MAX_SIZE_REACHED;
            }  //CameraLog.getInstance().i("onEncodingEnd because of user.");

        }
        // Cleanup
        mCurrentState = STATE_NOT_RECORDING;
        mDesiredState = STATE_NOT_RECORDING;
        mPreview.removeRendererFrameCallback(SnapshotVideoRecorder.this);
        mPreview = null;
        if (mOverlayDrawer != null) {
            mOverlayDrawer.release();
            mOverlayDrawer = null;
        }
        //synchronized (mEncoderEngineLock) { // Commented unnecessary synchronization blocks - Sreeni
        mEncoderEngine = null;
        //}
        dispatchResult();
    }

    @Override
    protected void onPauseVideoRecording() {
        CameraLog.getInstance().d("Test onPauseVideoRecording: ");
        mCurrentState = STATE_PAUSING;
        if (mMediaRecorder != null) {
            mMediaRecorder.pause();
            CameraLog.getInstance().d("Test Pausing VideoRecording: ");
            dispatchVideoRecordingPause();
        }
    }

    @Override
    protected void onResumeVideoRecording() {
        // not supported
        CameraLog.getInstance().d("Test onResumeVideoRecording: ");
        mCurrentState = STATE_RECORDING;
        if (mMediaRecorder != null) {
            mMediaRecorder.resume();
            CameraLog.getInstance().d("Test Resuming VideoRecording: ");
            dispatchVideoRecordingResume();
        }
    }
}
