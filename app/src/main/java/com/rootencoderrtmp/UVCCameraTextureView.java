package com.rootencoderrtmp;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.AttributeSet;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.NonNull;


import com.otaliastudios.cameraview.CameraLog;
import com.otaliastudios.cameraview.UsbCameraView;
import com.otaliastudios.cameraview.preview.RendererCameraPreview;
import com.otaliastudios.cameraview.preview.RendererFrameCallback;
import com.serenegiant.glutils.EGLBase;
import com.serenegiant.glutils.GLDrawer2D;
import com.serenegiant.glutils.es1.GLHelper;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import usb.widget.AspectRatioTextureView;
import usb.widget.CameraViewInterface;

/**
 * change the view size with keeping the specified aspect ratio.
 * if you set this view with in a FrameLayout and set property "android:layout_gravity="center",
 * you can show this view in the center of screen and keep the aspect ratio of content
 * XXX it is better that can set the aspect ratio as xml property
 */
public class UVCCameraTextureView extends AspectRatioTextureView    // API >= 14
        implements TextureView.SurfaceTextureListener, CameraViewInterface, RendererCameraPreview {

    private RenderHandler mRenderHandler;
    private Context mContext;

    //    protected static int mFrameNumber = -1;
    private static UsbCameraView mUvcCameraView;

    /**
     * for calculation of frame rate
     */
    //private final FpsCounter mFpsCounter = new FpsCounter();
    private int viewWidth, viewHeight;

    private static int mGlSurfaceTexture;
    private static Surface mGlSurface;
    private static Canvas mSurfaceCanvas;

    private static Set<RendererFrameCallback> mRendererFrameCallbacks;
    private static FrameUpdaterListener listener;
    private static boolean isPaused = false;

    private SimpleRtmpActivity mActivity;

    private static SurfaceTexture hdmiSurface;
    private OnSurfaceAvailableListener surfaceAvailableListener;

    public UVCCameraTextureView(final Context context) {
        this(context, null, 0);
        mContext = context;
        init();
    }

    public UVCCameraTextureView(final Context context, final AttributeSet attrs) {
        this(context, attrs, 0);
        mContext = context;
        init();
    }

    public UVCCameraTextureView(final Context context, final AttributeSet attrs, final int defStyle) {
        super(context, attrs, defStyle);
        mContext = context;
        setSurfaceTextureListener(this);
        init();
    }

    public void init() {
        CameraLog.getInstance().e("init onResume");
        mRendererFrameCallbacks = new CopyOnWriteArraySet<>();
        if (mContext instanceof SimpleRtmpActivity) {
            mActivity = ((SimpleRtmpActivity) mContext);
        }
    }

    public void setViewWidthHeight(int width, int height, UsbCameraView mUvcCameraView) {
        viewWidth = width;
        viewHeight = height;
        UVCCameraTextureView.mUvcCameraView = mUvcCameraView;
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == View.VISIBLE) { //onResume called
            CameraLog.getInstance().d("usb on resume");
            isPaused = false;
        } else {// onPause() called
            CameraLog.getInstance().d("usb on pause");
            isPaused = true;
        }
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) { //onresume() called
            CameraLog.getInstance().d("usb on resume");
            isPaused = false;
        } else { // onPause() called
            CameraLog.getInstance().d("usb on pause");
            isPaused = true;
        }
    }

    public interface OnSurfaceAvailableListener {
        void onSurfaceAvailable();
    }

    public void setSurfaceAvailableListener(OnSurfaceAvailableListener surfaceAvailableListener) {
        this.surfaceAvailableListener = surfaceAvailableListener;
    }


    @Override
    public void onSurfaceTextureAvailable(final SurfaceTexture surface, int width, int height) {
        CameraLog.getInstance().i("@@@ onSurfaceTextureAvailable: width + height" + width + " " + height);
        CameraLog.getInstance().i("@@@ onSurfaceTextureAvailable: viewWidth + viewHeight" + viewWidth + " " + viewHeight);

        if (mRenderHandler == null) {
            CameraLog.getInstance().i("@@@ mRenderHandler" + "created");
            mRenderHandler = RenderHandler.createHandler(mActivity, surface, width, height);
            if (surfaceAvailableListener != null)
                surfaceAvailableListener.onSurfaceAvailable();
            //mRenderHandler = RenderHandler.createHandler(mFpsCounter, surface, viewWidth, viewHeight);
        } else {
            mRenderHandler.resize(width, height);
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(final SurfaceTexture surface, final int width, final int height) {
        CameraLog.getInstance().i("@@@ onSurfaceTextureSizeChanged: width + height" + width + " " + height);
        if (mRenderHandler != null) {
            mRenderHandler.resize(width, height);
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(final SurfaceTexture surface) {
        CameraLog.getInstance().i("onSurfaceTextureDestroyed:" + surface);
        if (mRenderHandler != null) {
            mRenderHandler.release();
            mRenderHandler = null;
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(final SurfaceTexture surface) {
    }

    @Override
    public SurfaceTexture getSurfaceTexture() {
        return mRenderHandler != null ? mRenderHandler.getPreviewTexture() : null;
    }

    public Canvas onDrawViewBegin() {
        if (mGlSurface != null && mGlSurface.isValid()) {
            try {
                synchronized (this) {
                    mSurfaceCanvas = mGlSurface.lockCanvas(null);
                }
            } catch (Exception e) {
                CameraLog.getInstance().e("error while rendering view to gl: " + e);
            }
        }
        return mSurfaceCanvas;
    }

    public void onDrawViewEnd() {
        if (mSurfaceCanvas != null && mGlSurface.isValid()) {
            try {
                synchronized (this) {
                    mGlSurface.unlockCanvasAndPost(mSurfaceCanvas);
                }
            } catch (Exception e) {
                CameraLog.getInstance().e("error while rendering view to gl: " + e);
            }

        }
        mSurfaceCanvas = null;
    }

    @Override
    public void addRendererFrameCallback(@NonNull RendererFrameCallback callback) {
        CameraLog.getInstance().i("usb Test add callback: " + callback);
        mRendererFrameCallbacks.add(callback);
    }

    @Override
    public void removeRendererFrameCallback(@NonNull RendererFrameCallback callback) {
        CameraLog.getInstance().i("usb Test remove callback: " + callback);
        mRendererFrameCallbacks.remove(callback);
    }

    public void clearRenderFrameCallbacks() {
        if (mRendererFrameCallbacks != null) mRendererFrameCallbacks.clear();
    }

    public void setWebFrameListener(FrameUpdaterListener frameUpdaterListener) {
        listener = frameUpdaterListener;
    }


    /**
     * render camera frames on this view on a private thread
     */
    private static final class RenderHandler extends Handler
            implements SurfaceTexture.OnFrameAvailableListener {

        private static final int MSG_REQUEST_RENDER = 1;
        private static final int MSG_CREATE_SURFACE = 3;
        private static final int MSG_RESIZE = 4;
        private static final int MSG_TERMINATE = 9;

        private RenderThread mThread;
        private boolean mIsActive = true;

        public static RenderHandler createHandler(final Activity activity, final SurfaceTexture surface, final int width, final int height) { //final FpsCounter counter,

            final RenderThread thread = new RenderThread(activity, surface, width, height);
            //final RenderThread thread = new RenderThread(counter, surface, width, height);
            thread.start();
            return thread.getHandler();
        }

        private RenderHandler(final RenderThread thread) { //final FpsCounter counter,
            mThread = thread;
            //mFpsCounter = counter;
        }

        public final SurfaceTexture getPreviewTexture() {
            CameraLog.getInstance().v("getPreviewTexture:");
            if (mIsActive) {
                synchronized (mThread.mSync) {
                    sendEmptyMessage(MSG_CREATE_SURFACE);
                    try {
                        mThread.mSync.wait();
                    } catch (final InterruptedException e) {
                        CameraLog.getInstance().e("error while getPreviewTexture: " + e);
                    }
                    return mThread.mPreviewSurface;
                }
            } else {
                return null;
            }
        }

        public void resize(final int width, final int height) {
            CameraLog.getInstance().v("@@@ resize:");
            if (mIsActive) {
                synchronized (mThread.mSync) {
                    sendMessage(obtainMessage(MSG_RESIZE, width, height));
                    try {
                        mThread.mSync.wait();
                    } catch (final InterruptedException ignored) {
                    }
                }
            }
        }

        public final void release() {
            CameraLog.getInstance().v("release:");
            if (mIsActive) {
                mIsActive = false;
                removeMessages(MSG_REQUEST_RENDER);
                sendEmptyMessage(MSG_TERMINATE);
            }
        }

        @Override
        public final void onFrameAvailable(final SurfaceTexture surfaceTexture) {
            if (mIsActive) {
                //CameraLog.getInstance().e("onFrameAvailable", "@test");
//                mFpsCounter.count();
//                Analytics.trackEvent(" mFpsCounter " + mFpsCounter.getFps());
//                CameraLog.getInstance().d(" mFpsCounter " + mFpsCounter.getFps());
                sendEmptyMessage(MSG_REQUEST_RENDER);
                // draw to preview screen
                if (isPaused) {
                    if (listener != null) {
                        listener.onFrameUpdated();
                    }
                }
            }
        }

        @Override
        public final void handleMessage(final Message msg) {
            if (mThread == null) return;
            switch (msg.what) {
                case MSG_REQUEST_RENDER:
                    mThread.onDrawFrame();
                    break;
                case MSG_CREATE_SURFACE:
                    mThread.updatePreviewSurface();
                    break;
                case MSG_RESIZE:
                    mThread.resize(msg.arg1, msg.arg2);
                    break;
                case MSG_TERMINATE:
                    Looper.myLooper().quit();
                    mThread = null;
                    break;
                default:
                    super.handleMessage(msg);
            }
        }

        private static final class RenderThread extends Thread {
            private final Object mSync = new Object();
            private SurfaceTexture mSurface;
            private RenderHandler mHandler;
            private EGLBase mEgl;
            /**
             * IEglSurface instance related to this TextureView
             */
            private EGLBase.IEglSurface mEglSurface;
            private GLDrawer2D mDrawer;
            private int mTexId = -1;
            /**
             * SurfaceTexture instance to receive video images
             */
            private SurfaceTexture mPreviewSurface;
            private final float[] mStMatrix = new float[16];
            private final float[] mHDMIMatrix = new float[16];
            private final float[] mGLMatrix = new float[16];
            private int mViewWidth, mViewHeight;
            //private final FpsCounter mFpsCounter;
            private SurfaceTexture mSurfaceTexture;
            private final SimpleRtmpActivity mCameraActivity;

            /**
             * constructor
             *
             * @param surface: drawing surface came from TexureView
             */
            public RenderThread(final Activity activity, final SurfaceTexture surface, final int width, final int height) { //final FpsCounter fpsCounter,
                //mFpsCounter = fpsCounter;
                mCameraActivity = (SimpleRtmpActivity) activity;
                mSurface = surface;
                mViewWidth = width;
                mViewHeight = height;
                setName("RenderThread");
            }

            public final RenderHandler getHandler() {
                CameraLog.getInstance().v("RenderThread#getHandler:");
                synchronized (mSync) {
                    // create rendering thread
                    if (mHandler == null)
                        try {
                            mSync.wait();
                        } catch (final InterruptedException e) {
                            CameraLog.getInstance().e("error while getHandler: " + e);
                        }
                }
                return mHandler;
            }

            public void resize(final int width, final int height) {
                if (((width > 0) && (width != mViewWidth)) || ((height > 0) && (height != mViewHeight))) {
//                    CameraLog.getInstance().v("@@@ resize:");
                    mViewWidth = width;
                    mViewHeight = height;
                    updatePreviewSurface();
                } else {
//                    CameraLog.getInstance().v("@@@ resize:");
                    synchronized (mSync) {
                        mSync.notifyAll();
                    }
                }
            }

            public final void updatePreviewSurface() {
                CameraLog.getInstance().i("RenderThread#updatePreviewSurface:");
                synchronized (mSync) {
                    if (mPreviewSurface != null) {
                        CameraLog.getInstance().d("updatePreviewSurface:release mPreviewSurface");
                        mPreviewSurface.setOnFrameAvailableListener(null);
                        mPreviewSurface.release();
                        mPreviewSurface = null;
                    }
//                    mEglSurface.makeCurrent();

                    releaseSurface();
                    mGlSurfaceTexture = createTexture();
                    if (mGlSurfaceTexture > 0) {
                        //attach the texture to a surface.
                        //It's a clue class for rendering an android view to gl level
                        mSurfaceTexture = new SurfaceTexture(mGlSurfaceTexture);
                        mSurfaceTexture.setDefaultBufferSize(mViewWidth, mViewHeight);
                        mGlSurface = new Surface(mSurfaceTexture);
                    }

                    if (mTexId >= 0) {
                        mDrawer.deleteTex(mTexId);
                    }
                    // create texture and SurfaceTexture for input from camera
                    mTexId = mDrawer.initTex();
                    CameraLog.getInstance().v("updatePreviewSurface:tex_id=" + mTexId);
                    mPreviewSurface = new SurfaceTexture(mTexId);
                    mPreviewSurface.setDefaultBufferSize(mViewWidth, mViewHeight);
                    mPreviewSurface.setOnFrameAvailableListener(mHandler);

                    for (RendererFrameCallback callback : mRendererFrameCallbacks) {
                        callback.onRendererTextureCreated(mTexId);
                    }

                    // notify to caller thread that previewSurface is ready
                    mSync.notifyAll();
                }
            }

            /**
             * draw a frame (and request to draw for video capturing if it is necessary)
             */
            public final void onDrawFrame() {
                CameraLog.getInstance().d("onDrawFrame");
                // update texture(came from camera)
                mPreviewSurface.updateTexImage();
                mPreviewSurface.getTransformMatrix(mStMatrix);
                mSurfaceTexture.updateTexImage();
                mSurfaceTexture.getTransformMatrix(mGLMatrix);
                //mFpsCounter.update();

                // draw to preview screen

                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
                GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
                GLES30.glViewport(0, 0, mViewWidth, mViewHeight);
                mDrawer.draw(mTexId, mGLMatrix, 0);



                // notify video encoder if it exist
                if (mUvcCameraView.isTakingVideo()) {
                    for (RendererFrameCallback callback : mRendererFrameCallbacks) {
                        callback.onRendererFrame(mPreviewSurface, 270, 1F, 1F, mTexId, 0, 0
                                , 0, 0, false, false);
                    }
                }

                mEglSurface.swap();

            }

            private int createTexture() {
                int[] textures = new int[2];
                // Generate the texture to where android view will be rendered
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
                GLES30.glGenTextures(2, textures, 0);

                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textures[1]);

                GLES30.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
                GLES30.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
                GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
                GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
//                CameraLog.getInstance().i("hdmi newly created glsurface " + mGlSurfaceTexture);
                return textures[1];
            }

            public void releaseSurface() {
                if (mGlSurface != null) {
                    mGlSurface.release();
                }
                if (mSurfaceTexture != null) {
                    mSurfaceTexture.release();
                }
                mGlSurface = null;
                mSurfaceTexture = null;

                mSurfaceCanvas = null;
            }

            @Override
            public final void run() {
                CameraLog.getInstance().d(getName() + " started");
                init();
                Looper.prepare();
                synchronized (mSync) {
                    mHandler = new RenderHandler(this);
                    //mHandler = new RenderHandler(mFpsCounter, this);
                    mSync.notify();
                }
                Looper.loop();

                CameraLog.getInstance().d(getName() + " finishing");
                release();
                synchronized (mSync) {
                    mHandler = null;
                    mSync.notify();
                }
            }

            private void init() {
                CameraLog.getInstance().v("RenderThread#init:");
                // create EGLContext for this thread
                mEgl = EGLBase.createFrom(null, false, false);
                mEglSurface = mEgl.createFromSurface(mSurface);
                mEglSurface.makeCurrent();
                // create drawing object
                mDrawer = new GLDrawer2D(true);
            }

            private void release() {
                CameraLog.getInstance().v("RenderThread#release:");
                if (mDrawer != null) {
                    mDrawer.release();
                    mDrawer = null;
                }

                if (mRendererFrameCallbacks != null) {
                    mRendererFrameCallbacks.clear();
                }
                if (mPreviewSurface != null) {
                    mPreviewSurface.release();
                    mPreviewSurface = null;
                }
                if (hdmiSurface != null) {
                    hdmiSurface.release();
                    hdmiSurface = null;
                }
                if (mTexId >= 0) {
                    GLHelper.deleteTex(mTexId);
                    mTexId = -1;
                }
                if (mEglSurface != null) {
                    mEglSurface.release();
                    mEglSurface = null;
                }
                if (mSurface != null) {
                    mSurface.release();
                    mSurface = null;
                }
                if (mEgl != null) {
                    mEgl.release();
                    mEgl = null;
                }
            }
        }
    }
}
