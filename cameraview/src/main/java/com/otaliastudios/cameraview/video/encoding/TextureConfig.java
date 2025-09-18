package com.otaliastudios.cameraview.video.encoding;

import android.content.Context;
import android.opengl.EGLContext;

import androidx.annotation.NonNull;

import com.otaliastudios.cameraview.overlay.Overlay;
import com.otaliastudios.cameraview.overlay.OverlayDrawer;

/**
 * Video configuration to be passed as input to the constructor
 * of a {@link TextureMediaEncoder}.
 */
public class TextureConfig extends VideoConfig {

    public int textureId;
    public int mUsbtextureId;
    public int glUsbTextureId;
    public int glLogoTextureId;
    public int adsTextureId;
    public int hdmiTextureId;
    public Overlay.Target overlayTarget;
    public OverlayDrawer overlayDrawer;
    public int overlayRotation;
    public float scaleX;
    public float scaleY;
    public boolean bFrontCam;
    public EGLContext eglContext;
    public Context mcontext;

    @NonNull
    TextureConfig copy() {
        TextureConfig copy = new TextureConfig();
        copy(copy);
        copy.textureId = this.textureId;
        copy.mUsbtextureId = this.mUsbtextureId;
        copy.glUsbTextureId = this.glUsbTextureId;
        copy.glLogoTextureId = this.glLogoTextureId;
        copy.adsTextureId = this.adsTextureId;
        copy.hdmiTextureId = this.hdmiTextureId;
        copy.overlayDrawer = this.overlayDrawer;
        copy.overlayTarget = this.overlayTarget;
        copy.overlayRotation = this.overlayRotation;
        copy.scaleX = this.scaleX;
        copy.scaleY = this.scaleY;
        copy.bFrontCam = this.bFrontCam;
        copy.eglContext = this.eglContext;
        copy.mcontext = this.mcontext;
        return copy;
    }

    boolean hasOverlay() {
        return overlayDrawer != null;
    }
}
