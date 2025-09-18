package com.otaliastudios.cameraview.video.encoding;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.otaliastudios.cameraview.CameraLog;
import com.otaliastudios.cameraview.PreferenceUtil;
import com.otaliastudios.cameraview.filter.Filter;
import com.otaliastudios.cameraview.internal.GlTextureDrawer;
import com.otaliastudios.cameraview.internal.Pool;
import com.otaliastudios.opengl.core.EglCore;
import com.otaliastudios.opengl.surface.EglWindowSurface;

/**
 * Default implementation for video encoding.
 */
@RequiresApi(api = Build.VERSION_CODES.JELLY_BEAN_MR2)
public class TextureMediaEncoder extends VideoMediaEncoder<TextureConfig> {
    public final static String FRAME_EVENT = "frame";
    public final static String FILTER_EVENT = "filter";
    private final Context mContext;

    private EglCore mEglCore;
    private EglWindowSurface mWindow;
    private GlTextureDrawer mDrawer, mOverlayDrawer, mLogoOverlayDrawer, mHDMIDrawer, mAdsDrawer;
    private final boolean isIPCamera, isHdmi;
    private long mFirstTimeUs = Long.MIN_VALUE;
    private String DEVICE_RK3588 = "rk3588";
    private String DEVICE_A58 = "rk3588_s";


    private final Pool<Frame> mFramePool = new Pool<>(Integer.MAX_VALUE, new Pool.Factory<Frame>() {
        @Override
        public Frame create() {
            return new Frame();
        }
    });

    public TextureMediaEncoder(Context context, @NonNull TextureConfig config) {
        super(config.copy());
        mContext = context;
        CameraLog.getInstance().d("TextureMediaEncoder");
        //boolean isUsbCamera = PreferenceUtil.getInstance().getBooleanSharedPref(context, "usb_camera", false);
        isIPCamera = PreferenceUtil.getInstance().getBooleanSharedPref(context, "ip_camera", false);
        isHdmi = PreferenceUtil.getInstance().getBooleanSharedPref(context, "hdmi_camera", false);
    }

    /**
     * Should be acquired with {@link #acquireFrame()}, filled and then passed
     * to {@link MediaEncoderEngine#notify(String, Object)} with {@link #FRAME_EVENT}.
     */
    public static class Frame {
        private Frame() {
        }

        /**
         * Nanoseconds, in no meaningful time-base. Will be used for offsets only.
         * Typically this comes from {@link SurfaceTexture#getTimestamp()}.
         */
        public long timestampNanos;

        /**
         * Milliseconds in the {@link System#currentTimeMillis()} reference.
         * This is actually needed/read only for the first frame.
         */
        public long timestampMillis;

        /**
         * The transformation matrix for the base texture.
         */
        public float[] transform = new float[16];

        private long timestampUs() {
            return timestampNanos / 1000L;
        }
    }

    /**
     * Returns a new frame to be filled. See {@link Frame} for details.
     *
     * @return a new frame
     */
    @NonNull
    public Frame acquireFrame() {
        if (mFramePool.isEmpty()) {
            throw new RuntimeException("Need more frames than this! " +
                    "Need to increase the pool size.");
        } else {
            //noinspection ConstantConditions
            return mFramePool.get();
        }
    }

    @EncoderThread
    @Override
    protected void onPrepare(@NonNull MediaEncoderEngine.Controller controller, long maxLengthUs) {
        // We rotate the texture using transformRotation. Pass rotation=0 to super so that
        // no rotation metadata is written into the output file.
        CameraLog.getInstance().d("onPrepare");
        //int mTransformRotation = mConfig.rotation;
        mConfig.rotation = 0;
        super.onPrepare(controller, maxLengthUs);
        mEglCore = new EglCore(mConfig.eglContext, EglCore.FLAG_TRY_GLES3);
        mWindow = new EglWindowSurface(mEglCore, mSurface, true);
        mWindow.makeCurrent();
//        if (isUsbCamera || isIPCamera) {
//            mDrawer = new GlTextureDrawer(mConfig.mUsbtextureId);
//        } else
        mDrawer = new GlTextureDrawer(mConfig.textureId);//phone
        mOverlayDrawer = new GlTextureDrawer(mConfig.glUsbTextureId);//overlay
        mLogoOverlayDrawer = new GlTextureDrawer(mConfig.glLogoTextureId);//overlay2
        mAdsDrawer = new GlTextureDrawer(mConfig.adsTextureId);//Ads

//        mAdOverlayDrawer = new GlTextureDrawer(mConfig.glAdTextureId);//overlay2
        CameraLog.getInstance().d("cammy mAdOverlayDrawer "+mConfig.textureId+mConfig.glUsbTextureId+mConfig.glLogoTextureId+mConfig.adsTextureId);
        mHDMIDrawer = new GlTextureDrawer(mConfig.mUsbtextureId);//usb
    }

    /**
     * Any number of pending events greater than 1 means that we should skip this frame.
     * To avoid skipping too many frames, we'll use 2 for now, but this just means
     * that we'll be drawing the same frame twice.
     * <p>
     * When an event is posted, the textureId data has already been updated so we're
     * too late to draw the old one and it should be skipped.
     * <p>
     * This is especially important if we perform overlay drawing here, since that
     * makes this class thread busy and slows down the event dispatching.
     *
     * @param timestampUs frame timestamp
     * @return true to render
     */
    @Override
    protected boolean shouldRenderFrame(long timestampUs) {
//        CameraLog.getInstance().d("shouldRenderFrame");
        if (!super.shouldRenderFrame(timestampUs)) {
//            CameraLog.getInstance().i("shouldRenderFrame - Dropping frame because of super()");
            return false;
        } else //            CameraLog.getInstance().i("shouldRenderFrame - Dropping, we already have too many pending events:"+
            //                    getPendingEvents(FRAME_EVENT));
            if (mFrameNumber <= 10) {
                // Always render the first few frames, or muxer fails.
                return true;
            } else return getPendingEvents(FRAME_EVENT) <= 2;
    }

    @EncoderThread
    @Override
    protected void onEvent(@NonNull String event, @Nullable Object data) {
//        CameraLog.getInstance().d("onEvent");
        switch (event) {
            case FILTER_EVENT:
                //noinspection ConstantConditions
                onFilter((Filter) data);
                break;
            case FRAME_EVENT:
                //noinspection ConstantConditions
                onFrame((Frame) data);
                break;
        }
    }

    private void onFilter(@NonNull Filter filter) {
        mDrawer.setFilter(filter);
    }

    private void onFrame(@NonNull Frame frame) {
        if (!shouldRenderFrame(frame.timestampUs())) {
            mFramePool.recycle(frame);
            return;
        }
        // Notify we're got the first frame and its absolute time.
        if (mFrameNumber == 1) {
            if (mFirstTimeUs == Long.MIN_VALUE)
                mFirstTimeUs = frame.timestampUs();
            notifyFirstFrameMillis(frame.timestampMillis);
            //notifyFirstFrameMillis(frame.timestampNanos / 1000L);
        }

        drainOutput(false);
        CameraLog.getInstance().i("streaming onEvent -- drawing of frameNumber:" + mFrameNumber);

        // 1. We must scale this matrix like GlCameraPreview does, because it might have some
        // cropping. Scaling takes place with respect to the (0, 0, 0) point, so we must apply
        // a Translation to compensate.// 1. We must scale this matrix like GlCameraPreview does, because it might have some
        float[] transform = frame.transform;
        boolean hasUserOverlayValue = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "IS_OVERLAY");
        boolean isPIP = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "IS_PIP");
        boolean isHDMIFullscreen = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "hdmi_fullscreen");
        boolean isUSBFullScreen = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "usb_fullscreen");
        //boolean isUSBpip = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "usb_pip");
        boolean isHDMIpip = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "hdmi_pip");
        boolean isFontCam = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "phone_front_camera");
        boolean isADLoaded = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "loaded_ads");
        boolean isLogoLoaded = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "web_logo_loaded");
        boolean isAdsLoaded = PreferenceUtil.getInstance().getBooleanSharedPref(mContext, "loaded_ads");

        if (isIPCamera) {
            if (mFrameNumber % 200 == 0)
                CameraLog.getInstance().i("onEvent - frameNumber:" + mFrameNumber +
                        "timestampUs:" + frame.timestampUs() +
                        "thread:" + Thread.currentThread() +
                        "- gl rendering.");

            mDrawer.setTextureTransform(transform);
            if (isPIP) {
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                switch (mConfig.width) {
                    case 1920:
                        GLES30.glViewport(1170, 240, 720, 480);
                        break;
                    case 1280:
                        GLES30.glViewport(780, 160, 480, 320);
                        break;
                    case 854:
                        GLES30.glViewport(520, 108, 320, 216);
                        break;
                    default:
                        GLES30.glViewport(390, 80, 240, 160);
                        break;
                }
            }
            mDrawer.draw(frame.timestampUs());
            if (isPIP)
                GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
            if (hasUserOverlayValue) {
                mOverlayDrawer.setTextureTransform(transform);
                mOverlayDrawer.draw(frame.timestampUs());
                GLES30.glEnable(GLES30.GL_BLEND);
                GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
            }
        } else {
//            if(!isHdmi) {
//                Matrix.translateM(transform, 0, 0.5F, 0.5F, 0);
//                Matrix.rotateM(transform, 0, 270, 0, 0, 1);
//                Matrix.translateM(transform, 0, -0.5F, -0.5F, 0);
//            }
            if (isHDMIFullscreen) {
                //CameraLog.getInstance().i(" isHDMIFullscreen ");
                if (!Build.DEVICE.equals(DEVICE_A58)) {
                    CameraLog.getInstance().i("habeeb DEVICE_RK3588 ");
                    Matrix.translateM(transform, 0, 0.5F, 0.5F, 0);
//                  Matrix.rotateM(mStMatrix, 0, 270, 0, 0, 1);
                    Matrix.scaleM(transform, 0, -1, 1, 1);
                    Matrix.translateM(transform, 0, -0.5F, -0.5F, 0);
                }
                mDrawer.setTextureTransform(transform);
                if (isPIP) {
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                    switch (mConfig.width) {
                        case 1920:
                            GLES30.glViewport(1170, 240, 720, 480);
                            break;
                        case 1280:
                            GLES30.glViewport(780, 160, 480, 320);
                            break;
                        case 854:
                            GLES30.glViewport(520, 108, 320, 216);
                            break;
                        default:
                            GLES30.glViewport(390, 80, 240, 160);
                            break;
                    }
                }
                mDrawer.draw(frame.timestampUs());
                if (isPIP)
                    GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
            } else if (isUSBFullScreen) {
                CameraLog.getInstance().i(" isUSBFullScreen ");
                mHDMIDrawer.setTextureTransform(transform);
                if (isPIP) {
                    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                    switch (mConfig.width) {
                        case 1920:
                            GLES30.glViewport(1170, 240, 720, 480);
                            break;
                        case 1280:
                            GLES30.glViewport(780, 160, 480, 320);
                            break;
                        case 854:
                            GLES30.glViewport(520, 108, 320, 216);
                            break;
                        default:
                            GLES30.glViewport(390, 80, 240, 160);
                            break;
                    }
                }
                mHDMIDrawer.draw(frame.timestampUs());
                if (isPIP)
                    GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
            } else if (isHDMIpip) {
                CameraLog.getInstance().i(" isHDMIpip ");
                mHDMIDrawer.setTextureTransform(transform);
                mHDMIDrawer.draw(frame.timestampUs());
                switch (mConfig.width) {
                    case 1920:
                        GLES30.glViewport(0, 0, 720, 480);
                        break;
                    case 1280:
                        GLES30.glViewport(0, 0, 480, 320);
                        break;
                    case 854:
                        GLES30.glViewport(0, 0, 320, 216);
                        break;
                    default:
                        GLES30.glViewport(0, 0, 240, 160);
                        break;
                }
//                GLES30.glViewport(0, 0, 400, 400);
                mDrawer.setTextureTransform(transform);
                mDrawer.draw(frame.timestampUs());
//                if (isPIP)
//                    GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
            } else {
                CameraLog.getInstance().i(" else ");

                mDrawer.setTextureTransform(transform);
                mDrawer.draw(frame.timestampUs());
                switch (mConfig.width) {
                    case 1920:
                        GLES30.glViewport(0, 0, 720, 480);
                        break;
                    case 1280:
                        GLES30.glViewport(0, 0, 480, 320);
                        break;
                    case 854:
                        GLES30.glViewport(0, 0, 320, 216);
                        break;
                    default:
                        GLES30.glViewport(0, 0, 240, 160);
                        break;
                }
//                GLES30.glViewport(0, 0, 400, 400);
                mHDMIDrawer.setTextureTransform(transform);
                mHDMIDrawer.draw(frame.timestampUs());
//                if (isPIP)
//                    GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
            }
            GLES30.glViewport(0, 0, mConfig.width, mConfig.height);

            if (isAdsLoaded) {
                CameraLog.getInstance().i(" isAdsLoaded "+mConfig.adsTextureId);
                GLES30.glEnable(GLES30.GL_BLEND);
                GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
                GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
                mAdsDrawer.setTextureTransform(transform);
                mAdsDrawer.draw(frame.timestampUs());
            } else {
                if (isLogoLoaded) {
                    GLES30.glEnable(GLES30.GL_BLEND);
                    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
                    GLES30.glViewport(0, 0, mConfig.width, mConfig.height);
                    mLogoOverlayDrawer.setTextureTransform(transform);
                    mLogoOverlayDrawer.draw(frame.timestampUs());
                }

                if (hasUserOverlayValue) {
//                if (isFontCam) {
//                    CameraLog.getInstance().i("habi streaming isFontCam --:");
//                    Matrix.translateM(transform, 0, 0.5F, 0.5F, 0); // // Move coordinates back to [0,1]x[0,1].
//                    Matrix.scaleM(transform, 0, -1, 1, 1); // Appling horizontal flip.
//                    Matrix.translateM(transform, 0, -0.5F, -0.5F, 0);  // Center coordinates around origin.
               /* } else {
                    CameraLog.getInstance().i("habi streaming isFontCam elae--:");
                    Matrix.translateM(transform, 0, 0.5F, 0.5F, 0); // // Move coordinates back to [0,1]x[0,1].
                    Matrix.scaleM(transform, 0, 1, 1, 1); // Appling horizontal flip.
                    Matrix.translateM(transform, 0, -0.5F, -0.5F, 0);  // Center coordinates around origin.
                }*/

                    mOverlayDrawer.setTextureTransform(transform);
                    mOverlayDrawer.draw(frame.timestampUs());

                    GLES30.glEnable(GLES30.GL_BLEND);
                    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
                }
//            else {
//                if (hasUserOverlayValue) {
//                    Matrix.translateM(transform, 0, 0.5F, 0.5F, 0);
//                    mOverlayDrawer.setTextureTransform(transform);
//                    mOverlayDrawer.draw(frame.timestampUs());
//                }
//            }
            }
        }

        mWindow.setPresentationTime(frame.timestampNanos);
        mWindow.swapBuffers();
        mFramePool.recycle(frame);
        CameraLog.getInstance().i("streaming onEvent -- GL Rendered of frameNumber:" + mFrameNumber);
    }

    public void reDraw(int hdmiID, int adsId) {
        CameraLog.getInstance().d("$$$$ Texturemedia reDraw " + adsId);
        mConfig.mUsbtextureId = hdmiID;
        mDrawer = new GlTextureDrawer(mConfig.textureId);//phone
        mOverlayDrawer = new GlTextureDrawer(mConfig.glUsbTextureId);//overlay
        mHDMIDrawer = new GlTextureDrawer(hdmiID);//usb
        mAdsDrawer = new GlTextureDrawer(adsId);//Ads

    }

    @Override
    protected void onStopped() {
        super.onStopped();
        mFramePool.clear();
        if (mWindow != null) {
            mWindow.release();
            mWindow = null;
        }
        if (mDrawer != null) {
            mDrawer.release();
            mDrawer = null;
        }
        if (mEglCore != null) {
            mEglCore.release();
            mEglCore = null;
        }
    }
}
