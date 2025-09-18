package com.otaliastudios.cameraview.video.encoding;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import com.otaliastudios.cameraview.CameraLog;

import java.io.IOException;

/**
 * Base class for video encoding.
 * <p>
 * This uses {@link MediaCodec#createInputSurface()} to create an input {@link Surface}
 * into which we can write and that MediaCodec itself can read.
 * <p>
 * This makes everything easier with respect to the process explained in {@link MediaEncoder}
 * docs. We can skip the whole input part of acquiring an InputBuffer, filling it with data
 * and returning it to the encoder with {@link #encodeInputBuffer(InputBuffer)}.
 * <p>
 * All of this is automatically done by MediaCodec as long as we keep writing data into the
 * given {@link Surface}. This class alone does not do this - subclasses are required to do so.
 *
 * @param <C> the config object.
 */
@RequiresApi(api = Build.VERSION_CODES.JELLY_BEAN_MR2)
abstract class VideoMediaEncoder<C extends VideoConfig> extends MediaEncoder {

    //private static final String TAG = VideoMediaEncoder.class.getSimpleName();

    @SuppressWarnings("WeakerAccess")
    protected C mConfig;

    @SuppressWarnings("WeakerAccess")
    protected Surface mSurface;

    @SuppressWarnings("WeakerAccess")
    protected int mFrameNumber = -1;

    private boolean mSyncFrameFound = false;

    VideoMediaEncoder(@NonNull C config) {
        super("VideoEncoder");
        mConfig = config;
    }

    @EncoderThread
    @Override
    protected void onPrepare(@NonNull MediaEncoderEngine.Controller controller, long maxLengthUs) {

        /*int numCodecs = MediaCodecList.getCodecCount();
        for (int i = 0; i < numCodecs; i++) {
            MediaCodecInfo codecInfo = MediaCodecList.getCodecInfoAt(i);
            CameraLog.getInstance().i("TestMedia Codec : " + i + (codecInfo.isEncoder() ? "--Encoder--" : "--Decoder--") + "; Name: " + codecInfo.getName());
            if(codecInfo.isEncoder()) {
                String[] types = codecInfo.getSupportedTypes();
                for (String type : types) {
                    MediaCodecInfo.CodecCapabilities capabilities = codecInfo.getCapabilitiesForType(type);
                    for (int k = 0; k < capabilities.colorFormats.length; k++) {
                        CameraLog.getInstance().i("TestMedia capabilities. :" + capabilities.colorFormats[k]);
                    }
                    for (int k = 0; k < capabilities.profileLevels.length; k++) {
                        CameraLog.getInstance().i("TestMedia capabilities.profileLevels[k].profile . :" + capabilities.profileLevels[k].profile);
                        CameraLog.getInstance().i("TestMedia capabilities.profileLevels[k].level . :" + capabilities.profileLevels[k].level);
                    }
                }
            }
        }*/

/*        MediaFormat format = MediaFormat.createVideoFormat(mConfig.mimeType, mConfig.width,mConfig.height);*/
        CameraLog.getInstance().i("Test mConfig.width" + mConfig.width + ",mConfig.height" + mConfig.height + ",mConfig.frameRate:" + mConfig.frameRate +
                ",mConfig.bitRate:" + mConfig.bitRate + ",mConfig.mimeType" + mConfig.mimeType);

        MediaFormat format = MediaFormat.createVideoFormat("video/avc", mConfig.width, mConfig.height);

        // Failing to specify some of these can cause the MediaCodec configure() call to throw an
        // unhelpful exception. About COLOR_FormatSurface, see
        // https://stackoverflow.com/q/28027858/4288782
        // This just means it is an opaque, implementation-specific format that the device
        // GPU prefers. So as long as we use the GPU to draw, the format will match what
        // the encoder expects.

        /*int mKeyFrameInterval = 1;
        if (mConfig.frameRate >= 60) mKeyFrameInterval = 4;*/

        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, mConfig.bitRate); //5500 * 1000
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 15000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, mConfig.frameRate);//mConfig.frameRate);
        format.setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, 0.5f); // seconds between key frames!
        format.setInteger("rotation-degrees", mConfig.rotation);
        format.setInteger("profile", 8);
        format.setInteger("level", 2048);
        format.setInteger("rotation-degrees", 0);
        format.setInteger(MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
/*        try {
            if (mConfig.encoder != null) {
                mMediaCodec = MediaCodec.createByCodecName(mConfig.encoder);
            } else {
                mMediaCodec = MediaCodec.createEncoderByType(mConfig.mimeType);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }*/
        try {
            mMediaCodec = MediaCodec.createByCodecName(mConfig.encoder);
        } catch (IOException e) {
            e.printStackTrace();
        }
        CameraLog.getInstance().i("prepareVideoEncoder mConfig.encoder:  " + mConfig.encoder);

        mMediaCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        mSurface = mMediaCodec.createInputSurface();
        mMediaCodec.start();
    }

    @EncoderThread
    @Override
    protected void onStart() {
        // Nothing to do here. Waiting for the first frame.
        mFrameNumber = 0;
    }

    @EncoderThread
    @Override
    protected void onStop() {
//        CameraLog.getInstance().i("onStop"+ "setting mFrameNumber to 1 and signaling the end of input stream.");
        mFrameNumber = -1;
        // Signals the end of input stream. This is a Video only API, as in the normal case,
        // we use input buffers to signal the end. In the video case, we don't have input buffers
        // because we use an input surface instead.
        mMediaCodec.signalEndOfInputStream();
        drainOutput(true);
    }

    /**
     * The first frame that we write MUST have the BUFFER_FLAG_SYNC_FRAME flag set.
     * It sometimes doesn't because we might drop some frames in {@link #drainOutput(boolean)},
     * basically if, at the time, the muxer was not started yet, due to Audio setup being slow.
     * <p>
     * We can't add the BUFFER_FLAG_SYNC_FRAME flag to the first frame just because we'd like to.
     * But we can drop frames until we get a sync one.
     *
     * @param pool   the buffer pool
     * @param buffer the buffer
     */
    @Override
    protected void onWriteOutput(@NonNull OutputBufferPool pool, @NonNull OutputBuffer buffer) {
        if (!mSyncFrameFound) {
            CameraLog.getInstance().w("onWriteOutput:" + "sync frame not found yet. Checking.");
            int flag = MediaCodec.BUFFER_FLAG_KEY_FRAME;
            boolean hasFlag = (buffer.info.flags & flag) == flag;
            if (hasFlag) {
                CameraLog.getInstance().w("onWriteOutput:" + "SYNC FRAME FOUND!");
                mSyncFrameFound = true;
                super.onWriteOutput(pool, buffer);
            } else {
                CameraLog.getInstance().w("onWriteOutput:" + "DROPPING FRAME and requesting a sync frame soon.");
                Bundle params = new Bundle();
                params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                mMediaCodec.setParameters(params);
                pool.recycle(buffer);
            }
        } else {
            super.onWriteOutput(pool, buffer);
        }
    }

    @Override
    protected int getEncodedBitRate() {
//        CameraLog.getInstance().i("Test VideoEncoder getEncodedBitRate mConfig.bitRate:"+mConfig.bitRate);
        return mConfig.bitRate;
    }

    protected boolean shouldRenderFrame(long timestampUs) {
        if (timestampUs == 0) return false; // grafika said so
        if (mFrameNumber < 0) return false; // We were asked to stop.
        if (hasReachedMaxLength()) return false; // We were not asked yet, but we'll be soon.
        mFrameNumber++;
        return true;
    }
}
