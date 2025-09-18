package com.otaliastudios.cameraview.engine;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.otaliastudios.cameraview.CameraLog;
import com.otaliastudios.cameraview.StatsListener;
import com.otaliastudios.cameraview.VideoResult;
import com.otaliastudios.cameraview.preview.RendererCameraPreview;
import com.otaliastudios.cameraview.video.SnapshotVideoRecorder;
import com.otaliastudios.cameraview.video.VideoRecorder;

public class IPCameraEngine implements VideoRecorder.VideoResultListener {

    @SuppressWarnings("WeakerAccess")
    protected VideoRecorder mVideoRecorder;

    @EngineThread
    public final void onTakeVideoSnapshot(@NonNull final VideoResult.Stub stub, Context context,
                                          RendererCameraPreview preview, StatsListener statsListener) {
        CameraLog.getInstance().i("rtsp onTakeVideoSnapshot with stub: "+stub);
        mVideoRecorder = new SnapshotVideoRecorder(this, context, preview,statsListener);
        mVideoRecorder.start(stub);
    }

    public final boolean isTakingVideo() {
        return mVideoRecorder != null && mVideoRecorder.isRecording();
    }

    public final boolean isRecordingPaused() {
        return mVideoRecorder != null && mVideoRecorder.isRecordingPaused();
    }

    @EngineThread
    public void pauseVideoRecording() {
        if (mVideoRecorder != null) {
            mVideoRecorder.pauseVideoRecording();
        }
    }
    @EngineThread
    public void resumeVideoRecording() {
        if (mVideoRecorder != null) {
            mVideoRecorder.resumeVideoRecording();
        }
    }

    @EngineThread
    public void stopVideo() {
        CameraLog.getInstance().i("rtsp stopVideo(): ");
        if (mVideoRecorder != null) {
            CameraLog.getInstance().i("rtsp stopVideo(): mVideoRecorder != null");
            // This should synchronously call onVideoResult that will reset the repeating builder
            // to the PREVIEW template. This is very important.
            mVideoRecorder.stop(true);
            mVideoRecorder = null;
        }
    }

    @Override
    public void onVideoResult(@Nullable VideoResult.Stub result, @Nullable Exception exception) {
        //CameraLog.getInstance().i("usb onVideoResult result: "+result.file);
    }

    @Override
    public void onVideoRecordingStart() {
        CameraLog.getInstance().i("rtsp onVideoRecordingStart");
    }

    @Override
    public void onVideoRecordingEnd() {
        CameraLog.getInstance().i("rtsp onVideoRecordingEnd");
    }

    @Override
    public void onVideoRecordingPause() {
        CameraLog.getInstance().i("rtsp onVideoRecordingPause");
    }

    @Override
    public void onVideoRecordingResume() {
        CameraLog.getInstance().i("rtsp onVideoRecordingResume");
    }
}
