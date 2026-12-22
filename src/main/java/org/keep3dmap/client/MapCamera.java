package org.keep3dmap.client;

import org.joml.Matrix4f;

/**
 * One camera for both modes: pitch 90 with a narrow field of view reads as a flat map,
 * lower pitches with a wider one as free 3D.
 */
public final class MapCamera {
    public float focusX;
    public float focusY;
    public float focusZ;
    /** Blocks visible from the center to the top of the screen. */
    public float halfHeight = 256;
    public float yaw;
    public float pitch = 90;

    private float fov() {
        float t = Math.max(0, Math.min(1, (90 - pitch) / 35f));
        return (float) Math.toRadians(10 + 35 * t);
    }

    private float distance() {
        return (float) (halfHeight / Math.tan(fov() / 2));
    }

    /** Relative to the focus point. */
    public Matrix4f view() {
        return new Matrix4f()
                .translate(0, 0, -distance())
                .rotateX((float) Math.toRadians(pitch))
                .rotateY((float) Math.toRadians(yaw));
    }

    /** Near and far are swapped because the game uses reversed depth. */
    public Matrix4f projection(float aspect, boolean zeroToOne) {
        float distance = distance();
        float margin = halfHeight * 6 + 600;
        return new Matrix4f().setPerspective(fov(), aspect, distance + margin,
                Math.max(1, distance - margin), zeroToOne);
    }
}
