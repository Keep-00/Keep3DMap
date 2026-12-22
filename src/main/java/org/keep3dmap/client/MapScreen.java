package org.keep3dmap.client;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

public class MapScreen extends Screen {
    private static final float ENTER_3D = 160;
    private static final float LEAVE_3D = 220;
    private static final float TILTED = 55;

    private final MapCamera camera = new MapCamera();
    private boolean threeDimensional;
    private float targetPitch = 90;
    private long lastFrame;

    public MapScreen() {
        super(Component.translatable("screen.keep3dmap.map"));
        centerOnPlayer();
    }

    private void centerOnPlayer() {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        camera.focusX = (float) player.getX();
        camera.focusY = (float) player.getY();
        camera.focusZ = (float) player.getZ();
    }

    private void setThreeDimensional(boolean value) {
        if (value == threeDimensional) {
            return;
        }
        threeDimensional = value;
        targetPitch = value ? TILTED : 90;
        if (!value) {
            camera.yaw = 0;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        MapSession session = MapClient.session();
        if (session == null) {
            return;
        }
        long now = Util.getMillis();
        float blend = lastFrame == 0 ? 0 : Math.min(1, (now - lastFrame) / 120f);
        lastFrame = now;
        camera.pitch += (targetPitch - camera.pitch) * blend;

        graphics.submitPictureInPictureRenderState(new MapPipRenderer.State(width, height, session, camera));
        graphics.nextStratum();
        drawPlayer(graphics);
        String mode = threeDimensional ? "3D" : "2D";
        graphics.text(font, mode + "  x " + (int) camera.focusX + "  z " + (int) camera.focusZ, 6, 6, 0xFFFFFFFF);
    }

    private void drawPlayer(GuiGraphicsExtractor graphics) {
        var player = minecraft.player;
        if (player == null) {
            return;
        }
        Matrix4f matrix = camera.projection((float) width / height, false).mul(camera.view());
        float x = (float) player.getX() - camera.focusX;
        float y = (float) player.getY() - camera.focusY;
        float z = (float) player.getZ() - camera.focusZ;
        float yaw = (float) Math.toRadians(player.getYRot());
        float[] at = project(matrix, x, y, z);
        float[] ahead = project(matrix, x - (float) Math.sin(yaw) * 8, y, z + (float) Math.cos(yaw) * 8);
        if (at == null || ahead == null) {
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(at[0], at[1]);
        // The arrow is drawn pointing up, then rotated towards where the player looks.
        graphics.pose().rotate((float) (Math.atan2(ahead[1] - at[1], ahead[0] - at[0]) + Math.PI / 2));
        for (int row = 0; row < 8; row++) {
            int half = row / 2 + 1;
            graphics.fill(-half - 1, row - 5, half + 1, row - 3, 0xFF000000);
        }
        for (int row = 0; row < 8; row++) {
            int half = row / 2;
            graphics.fill(-half, row - 4, half + 1, row - 3, 0xFFFF4040);
        }
        graphics.pose().popMatrix();
    }

    private float[] project(Matrix4f matrix, float x, float y, float z) {
        Vector4f v = matrix.transform(new Vector4f(x, y, z, 1));
        if (v.w <= 0) {
            return null;
        }
        return new float[] {(v.x / v.w + 1) / 2 * width, (1 - v.y / v.w) / 2 * height};
    }

    /** Moves the focus along the ground, relative to the camera heading. */
    private void pan(float right, float up) {
        double yaw = Math.toRadians(camera.yaw);
        float forward = up / (float) Math.max(0.35, Math.sin(Math.toRadians(camera.pitch)));
        camera.focusX += (float) (right * Math.cos(yaw) + forward * Math.sin(yaw));
        camera.focusZ += (float) (right * Math.sin(yaw) - forward * Math.cos(yaw));
    }

    private void zoom(float amount) {
        camera.halfHeight = (float) Math.max(24, Math.min(2000, camera.halfHeight * Math.pow(1.15, -amount)));
        if (camera.halfHeight < ENTER_3D && amount > 0) {
            setThreeDimensional(true);
        } else if (camera.halfHeight > LEAVE_3D && amount < 0) {
            setThreeDimensional(false);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            float blocksPerPixel = camera.halfHeight * 2 / height;
            pan((float) -dx * blocksPerPixel, (float) dy * blocksPerPixel);
        } else if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            setThreeDimensional(true);
            float speed = MapConfig.ROTATE_SENSITIVITY.get().floatValue() * 0.4f;
            camera.yaw += (float) dx * speed;
            targetPitch = Math.max(15, Math.min(90, targetPitch + (float) dy * speed));
            camera.pitch = targetPitch;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        zoom((float) scrollY * MapConfig.ZOOM_SENSITIVITY.get().floatValue());
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (MapClient.OPEN_MAP.matches(event)) {
            onClose();
            return true;
        }
        // Key repeat provides continuous movement while a key is held.
        float step = camera.halfHeight * 0.08f;
        int key = event.key();
        if (key == InputConstants.KEY_W) {
            pan(0, step);
        } else if (key == InputConstants.KEY_S) {
            pan(0, -step);
        } else if (key == InputConstants.KEY_A) {
            pan(-step, 0);
        } else if (key == InputConstants.KEY_D) {
            pan(step, 0);
        } else if (key == InputConstants.KEY_Q && threeDimensional) {
            camera.yaw -= 6;
        } else if (key == InputConstants.KEY_E && threeDimensional) {
            camera.yaw += 6;
        } else if (key == InputConstants.KEY_SPACE) {
            centerOnPlayer();
        } else if (key == InputConstants.KEY_TAB) {
            setThreeDimensional(!threeDimensional);
        } else {
            return super.keyPressed(event);
        }
        return true;
    }
}
