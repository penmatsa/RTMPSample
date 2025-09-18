package com.otaliastudios.cameraview;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.otaliastudios.cameraview.controls.Audio;
import com.otaliastudios.cameraview.controls.Preview;
import com.otaliastudios.cameraview.controls.VideoCodec;
import com.otaliastudios.cameraview.engine.UsbCameraEngine;
import com.otaliastudios.cameraview.preview.RendererCameraPreview;
import com.otaliastudios.cameraview.size.Size;

import java.io.File;

public class UsbCameraView extends FrameLayout {

    // Components
    private final Handler mUiHandler;

    private boolean mKeepScreenOn;
    protected UsbCameraEngine mUsbCameraEngine = new UsbCameraEngine();

    public UsbCameraView(@NonNull Context context) {
        super(context);
        mUiHandler = new Handler(Looper.getMainLooper());
    }

    public UsbCameraView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mUiHandler = new Handler(Looper.getMainLooper());
    }

    /**
     * Starts recording a fast, low quality video snapshot. Video will be written to the given file,
     * so callers should ensure they have appropriate permissions to write to the file.
     * <p>
     * Throws an exception if API level is below 18, or if the preview being used is not
     * {@link Preview#GL_SURFACE}.
     *
     * @param file    a file where the video will be saved
     * @param rtmpUrl to stream the video
     */
    public void takeVideoSnapshot(@NonNull File file, int videoBitrate, String rtmpUrl, Size size, int fpsValue,
                                  boolean isRec, boolean isStreamOnly, int audioSource, Context context,
                                  RendererCameraPreview preview,StatsListener statsListener) {
        CameraLog.getInstance().i("usb Inside takeVideoSnapshot method");
        VideoResult.Stub stub = new VideoResult.Stub();
        //mCameraEngine.takeVideoSnapshot(stub, file, rtmpUrl, size, fpsValue, videoBitrate, isRec, isStreamOnly, context, listener);
        stub.file = file;
        stub.rtmpUrl = rtmpUrl;
        stub.size = size;
        if (fpsValue != 0) stub.videoFrameRate = fpsValue;
        stub.videoBitRate = videoBitrate;
        stub.isRec = isRec;
        stub.isStreamOnly = isStreamOnly;
        stub.context = context;
        stub.videoCodec = getVideoCodec();
        stub.audio = getAudio();
        stub.audioSource = audioSource;
        stub.statsListener = statsListener;

        CameraLog.getInstance().i("usb Test onTakeVideoSnapshot");
        mUsbCameraEngine.onTakeVideoSnapshot(stub, context, preview,statsListener);

        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                mKeepScreenOn = getKeepScreenOn();
                if (!mKeepScreenOn) setKeepScreenOn(true);
            }
        });
    }

    public VideoCodec getVideoCodec() {
        return VideoCodec.fromValue(2); //2 - h-264
    }

    public Audio getAudio() {
        return Audio.fromValue(3); //3 - Stereo
    }


    public boolean isTakingVideo() {
        return mUsbCameraEngine.isTakingVideo();
    }

    public boolean isRecordingPaused() {
        return mUsbCameraEngine.isRecordingPaused();
    }

    /*
     * To pause the recording
     * */
    public void pauseVideoRecording() {
        mUsbCameraEngine.pauseVideoRecording();
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (getKeepScreenOn() != mKeepScreenOn) setKeepScreenOn(mKeepScreenOn);
            }
        });
    }

    public void resumeVideoRecording() {
        mUsbCameraEngine.resumeVideoRecording();
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (getKeepScreenOn() != mKeepScreenOn) setKeepScreenOn(mKeepScreenOn);
            }
        });
    }

    /**
     * Stops capturing video being recorded, if there was any.
     */
    public void stopVideo() {
        mUsbCameraEngine.stopVideo();
        mUiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (getKeepScreenOn() != mKeepScreenOn) setKeepScreenOn(mKeepScreenOn);
            }
        });
    }
}
