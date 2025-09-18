package com.rootencoderrtmp;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.pedro.common.ConnectChecker;
import com.pedro.library.generic.GenericStream;
import com.pedro.library.rtmp.RtmpCamera2;
import com.pedro.library.util.BitrateAdapter;

public class RootEncoderRtmpActivity extends AppCompatActivity implements ConnectChecker {
    private static final int REQUEST = 123;
    private AutoFitTextureView textureView;
    private Button btnStart;
    private EditText etUrl;
    private GenericStream genericStream;
    private boolean streaming = false;

    int sampleRate = 44100;
    boolean isStereo = true;
    int aBitrate = 128 * 1024;

    private int fpsValue = 30;
    private int video_bitrate = 4000 * 1024;

    private int recordBitrate = 4000 * 1024;

    private int encoderWidth = 1080, encoderHeight = 720;
    private BitrateAdapter bitrateAdapter;
    private TextView bitrate_tv;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_root_publisher);

        textureView = findViewById(R.id.surfacePublisher);
        bitrate_tv = findViewById(R.id.bitrateTV);
        btnStart = findViewById(R.id.btnStartPub);
        etUrl = findViewById(R.id.etPublishUrl);

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = etUrl.getText().toString().trim();
                if (url.isEmpty()) {
                    Toast.makeText(RootEncoderRtmpActivity.this, "Enter RTMP URL", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!streaming) startPublish(url);
                else stopPublish();
            }
        });

        if (!hasPermissions()) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.INTERNET}, REQUEST);
        } else {
            initPublisher();
        }
    }

    private boolean hasPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void initPublisher() {
        try {
            genericStream = new GenericStream(this, this);
            genericStream.prepareAudio(sampleRate, isStereo, aBitrate);
            genericStream.prepareVideo(encoderWidth, encoderHeight, video_bitrate, fpsValue,
                    2, 0, -1, -1, encoderWidth, encoderHeight, recordBitrate);
            genericStream.startPreview(textureView, true);
            genericStream.getStreamClient().setReTries(10);
            bitrateAdapter = new BitrateAdapter(new BitrateAdapter.Listener() {
                @Override
                public void onBitrateAdapted(int bitrate) {
                    genericStream.setVideoBitrateOnFly(bitrate);
                    bitrateAdapter.setMaxBitrate(video_bitrate+aBitrate);
                }
            });
        } catch (Exception e) {
            e.printStackTrace();
            Toast.makeText(this, "Init failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startPublish(String url) {
        if (genericStream == null) initPublisher();
        if (genericStream != null && genericStream.isOnPreview()) {
            genericStream.startStream(url);
            streaming = true;
            btnStart.setText("Stop");
        } else {
            Toast.makeText(this, "Error prepare", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopPublish() {
        if (genericStream != null) {
            genericStream.stopStream();
            streaming = false;
            btnStart.setText("Start");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        if (requestCode == REQUEST) {
            boolean ok = true;
            for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) initPublisher();
            else Toast.makeText(this, "Permissions required", Toast.LENGTH_LONG).show();
        } else super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    public void onConnectionStarted(@NonNull String s) {

    }

    @Override
    public void onConnectionSuccess() {
        runOnUiThread(() -> Toast.makeText(this, "Connected", Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onConnectionFailed(@NonNull String s) {

        if(genericStream.getStreamClient().reTry(4000,s.toString(),null)){

        }else{
            runOnUiThread(() -> Toast.makeText(this, "Failed: " + s.toString(), Toast.LENGTH_LONG).show());
        }

    }

    @Override
    public void onDisconnect() {
        runOnUiThread(() -> Toast.makeText(this, "Disconnected", Toast.LENGTH_SHORT).show());
    }

    @Override
    public void onAuthError() {

    }

    @Override
    public void onAuthSuccess() {

    }

    @Override
    public void onNewBitrate(long bitrate) {
        bitrateAdapter.adaptBitrate(bitrate,true);

        if (bitrate > 0) {
            bitrate_tv.setText(bitrate / 1024 + " Kbps");
        }
    }
}
