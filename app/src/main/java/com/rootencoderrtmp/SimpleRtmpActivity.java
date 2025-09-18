package com.rootencoderrtmp;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.text.Html;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.text.HtmlCompat;

import com.otaliastudios.cameraview.StatsListener;
import com.otaliastudios.cameraview.UsbCameraView;
import com.otaliastudios.cameraview.preview.RendererCameraPreview;
import com.otaliastudios.cameraview.size.Size;

import java.io.File;
import java.io.IOException;
import java.util.Collections;

import usb.widget.CameraViewInterface;

// NOTE: This activity tries to use the SimpleRtmp client library (faucamp/SimpleRtmp) for RTMP playback.
// SimpleRtmp focuses on client-side RTMP and historically was used for playback. If the library's API differs,
// Gradle will still sync but you may need to adapt imports/method calls depending on the published artifact.
public class SimpleRtmpActivity extends AppCompatActivity implements StatsListener{
    private static final int REQUEST = 123;
    private EditText etUrl;
    private Button btnPlay;
    private UVCCameraTextureView textureView;
    private CameraManager cameraManager;
    private HandlerThread backgroundThread;
    private CameraCaptureSession captureSession;
    private Handler backgroundHandler;
    private UsbCameraView mUvcCameraView;

    public int fpsValue = 30;
    public int video_bitrate = 4000 * 1024;
    public int encoderWidth = 1080, encoderHeight = 720;
    public int audioSource = 1;
    public CameraViewInterface mCameraViewInterface;

    public AppCompatTextView bitrate_tv;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_player);

        etUrl = findViewById(R.id.etRtmpUrl);
        btnPlay = findViewById(R.id.btnPlay);

        textureView = findViewById(R.id.textureView);
        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);


        startBackgroundThread();

        mUvcCameraView = new UsbCameraView(this);
        bitrate_tv = findViewById(R.id.bitrate_tv);

        textureView.setViewWidthHeight(1280, 720, mUvcCameraView);
        textureView.bringToFront();

        mCameraViewInterface = textureView;

        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = etUrl.getText().toString().trim();
                if (url.isEmpty()) {
                    Toast.makeText(SimpleRtmpActivity.this, "Enter RTMP URL", Toast.LENGTH_SHORT).show();
                    return;
                }

                if(mUvcCameraView.isTakingVideo()){
                    mUvcCameraView.stopVideo();
                    btnPlay.setText("Play RTMP (SimpleRtmp)");
                }else{
                    startVideo(video_bitrate,url, new Size(encoderWidth, encoderHeight),fpsValue,false,true,SimpleRtmpActivity.this);

                }
                // Best-effort: user will need to connect playback using the library's API.
              //  Toast.makeText(SimpleRtmpActivity.this, "Attempting playback via SimpleRtmp (see README)", Toast.LENGTH_LONG).show();
            }
        });

        if (!hasPermissions()) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.INTERNET,Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST);
        }else{
            openCamera();
        }


    }

    private boolean hasPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (requestCode == REQUEST) {
            // no-op for playback
        } else super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private void openCamera() {
        try {
            String cameraId = cameraManager.getCameraIdList()[0]; // back camera
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.CAMERA}, 1);
                return;
            }
            cameraManager.openCamera(cameraId, stateCallback, backgroundHandler);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private CameraDevice cameraDevice;
    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            cameraDevice = camera;

            final Handler handler = new Handler(Looper.getMainLooper());
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startPreview();
                }
            }, 1000);

        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            camera.close();
            cameraDevice = null;
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            camera.close();
            cameraDevice = null;
        }
    };

    private void startPreview() {
        if (cameraDevice == null || textureView==null ) return;

        SurfaceTexture texture = mCameraViewInterface.getSurfaceTexture();

        if(texture==null){
            return;
        }
        texture.setDefaultBufferSize(1280, 720);
        Surface surface = new Surface(texture);

        try {
            final CaptureRequest.Builder previewRequestBuilder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewRequestBuilder.addTarget(surface);

            cameraDevice.createCaptureSession(Collections.singletonList(surface),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(@NonNull CameraCaptureSession session) {
                            captureSession = session;
                            try {
                                previewRequestBuilder.set(CaptureRequest.CONTROL_MODE,
                                        CameraMetadata.CONTROL_MODE_AUTO);
                                captureSession.setRepeatingRequest(
                                        previewRequestBuilder.build(),
                                        null,
                                        backgroundHandler
                                );
                            } catch (CameraAccessException e) {
                                e.printStackTrace();
                            }
                        }

                        @Override
                        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                        }
                    },
                    backgroundHandler
            );
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
    }

    private void startBackgroundThread() {
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (backgroundThread != null) {
            backgroundThread.quitSafely();
            try {
                backgroundThread.join();
                backgroundThread = null;
                backgroundHandler = null;
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
    }


    public void startVideo(int video_bitrate, String rtmpUrl, Size size, int fpsValue,
                           boolean isRec, boolean isStreamOnly, StatsListener statsListener){

        File outFile = new File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "dummy.mp4");


        Log.e("mediaFile",outFile.getPath());

        if(!outFile.exists()){
            try {
                outFile.createNewFile();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                mUvcCameraView.takeVideoSnapshot(outFile, video_bitrate, rtmpUrl, size, fpsValue, isRec, isStreamOnly ,audioSource
                        ,SimpleRtmpActivity.this,textureView,statsListener);
            }
        }).start();


    }

    @Override
    public void onBitrate(long bitrate) {

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                bitrate_tv.setText(
                        Html.fromHtml(getString(R.string.bitrate_text, (bitrate / (1024))), HtmlCompat.FROM_HTML_MODE_LEGACY));
            }
        });

    }

    @Override
    public void onNetworkSpeed(float speed) {

    }

    @Override
    public void onDisconnectRtmp() {

    }

    @Override
    public void onConnectRtmp(String url) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                btnPlay.setText("STOP");
            }
        });

    }

    @Override
    public void onConnectionFailRtmp(boolean isSuccess, String reason) {

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                btnPlay.setText("Play RTMP (SimpleRtmp)");
            }
        });

    }

    @Override
    public void onNoAudioConnection() {

    }

    @Override
    public boolean isEncoderStarted(boolean isStarted) {
        return false;
    }
}

