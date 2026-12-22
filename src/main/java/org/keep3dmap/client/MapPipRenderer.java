package org.keep3dmap.client;

import java.util.Objects;

import org.joml.Matrix3x2f;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

/** Draws the map into the offscreen texture that the GUI then shows. */
public class MapPipRenderer extends PictureInPictureRenderer<MapPipRenderer.State> {
    public record State(Matrix3x2f pose, int x0, int y0, int x1, int y1, ScreenRectangle bounds,
            ScreenRectangle scissorArea, MapSession session, MapCamera camera) implements PictureInPictureRenderState {
        public State(int width, int height, MapSession session, MapCamera camera) {
            this(new Matrix3x2f(), 0, 0, width, height, new ScreenRectangle(0, 0, width, height), null, session, camera);
        }

        @Override
        public float scale() {
            return 1;
        }
    }

    @Override
    public Class<State> getRenderStateClass() {
        return State.class;
    }

    @Override
    protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
        MapRenderer.INSTANCE.render(state.session, state.camera, state.x1 - state.x0, state.y1 - state.y0,
                Objects.requireNonNull(textureView), Objects.requireNonNull(depthTextureView));
    }

    @Override
    protected String getTextureLabel() {
        return "keep3dmap";
    }
}
