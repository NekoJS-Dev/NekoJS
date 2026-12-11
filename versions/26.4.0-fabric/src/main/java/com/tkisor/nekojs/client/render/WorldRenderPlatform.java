package com.tkisor.nekojs.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

/// Minecraft 26.4 staged line submission supporting both standalone draws outside an active
/// `RenderPass` and pre-uploaded batches drawn into an active `RenderPass`.
public final class WorldRenderPlatform {
    private static StagedVertexBuffer activeStage;
    private static StagedVertexBuffer.Draw activeDraw;
    private static boolean activeHasVertices;

    private WorldRenderPlatform() {}

    /// Pre-uploaded line batch built before the main `RenderPass` begins so in-pass callbacks can
    /// submit geometry into the event-provided `RenderPass` without invoking `upload()` mid-pass.
    public static final class PreparedBatch implements AutoCloseable {
        private final StagedVertexBuffer stage;
        private final StagedVertexBuffer.Draw draw;
        private final RenderType renderType;
        private boolean closed;

        private PreparedBatch(StagedVertexBuffer stage, StagedVertexBuffer.Draw draw, RenderType renderType) {
            this.stage = stage;
            this.draw = draw;
            this.renderType = renderType;
        }

        /// Draws this uploaded batch into an already-active `RenderPass`.
        public void drawInto(RenderPass renderPass) {
            if (closed || renderPass == null) {
                return;
            }
            withCameraModelView(() -> {
                var prepared = renderType.prepare();
                var info = stage.getExecuteInfo(draw);
                if (info != null) {
                    prepared.drawFromBuffer(info, renderPass);
                }
            });
        }

        /// Draws this uploaded batch using its own non-clearing `RenderPass` after the main pass ends.
        public void drawStandalone() {
            if (closed) {
                return;
            }
            var mainTarget = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            if (mainTarget == null || mainTarget.getColorTextureView() == null) {
                return;
            }
            withCameraModelView(() -> {
                var prepared = renderType.prepare();
                var info = stage.getExecuteInfo(draw);
                if (info != null) {
                    var layout = mainTarget.hasDepth()
                            ? RenderPassLayouts.COLOR_DEPTH
                            : RenderPassLayouts.COLOR_ONLY;
                    try (RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                            () -> "NekoJS world lines",
                            layout,
                            mainTarget.getColorTextureView(),
                            Optional.empty(),
                            mainTarget.hasDepth() ? mainTarget.getDepthTextureView() : null,
                            OptionalDouble.empty())) {
                        prepared.drawFromBuffer(info, renderPass);
                    }
                }
            });
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                stage.close();
            }
        }
    }

    /// Captures all `WorldRenderPlatform.draw(...)` calls emitted by `emitter` into a single
    /// `StagedVertexBuffer` and uploads it outside any active `RenderPass`. Returns `null` if no
    /// geometry was emitted.
    public static PreparedBatch prepareBatch(Runnable emitter) {
        var lines = RenderTypes.linesTranslucent();
        var stage = new StagedVertexBuffer(() -> "NekoJS world lines", RenderType.TRANSIENT_BUFFER_SIZE);
        boolean keepOpen = false;
        StagedVertexBuffer previousStage = activeStage;
        StagedVertexBuffer.Draw previousDraw = activeDraw;
        boolean previousHasVertices = activeHasVertices;
        try {
            var draw = stage.appendDraw(lines.format(), lines.primitiveTopology());
            activeStage = stage;
            activeDraw = draw;
            activeHasVertices = false;
            emitter.run();
            if (!activeHasVertices) {
                return null;
            }
            stage.upload();
            keepOpen = true;
            return new PreparedBatch(stage, draw, lines);
        } finally {
            activeStage = previousStage;
            activeDraw = previousDraw;
            activeHasVertices = previousHasVertices;
            if (!keepOpen) {
                stage.close();
            }
        }
    }

    static void draw(Consumer<VertexConsumer> vertices) {
        if (activeStage != null && activeDraw != null) {
            vertices.accept(activeStage.getVertexBuilder(activeDraw));
            activeHasVertices = true;
            return;
        }
        var mainTarget = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (mainTarget == null || mainTarget.getColorTextureView() == null) {
            return;
        }
        var lines = RenderTypes.linesTranslucent();
        // The vanilla shared stage can still belong to an in-flight feature frame here.
        try (var stage = new StagedVertexBuffer(() -> "NekoJS world lines", RenderType.TRANSIENT_BUFFER_SIZE)) {
            var draw = stage.appendDraw(lines.format(), lines.primitiveTopology());
            vertices.accept(stage.getVertexBuilder(draw));
            stage.upload();
            withCameraModelView(() -> {
                var prepared = lines.prepare();
                var info = stage.getExecuteInfo(draw);
                if (info != null) {
                    var layout = mainTarget.hasDepth()
                            ? RenderPassLayouts.COLOR_DEPTH
                            : RenderPassLayouts.COLOR_ONLY;
                    try (RenderPass renderPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                            () -> "NekoJS world lines",
                            layout,
                            mainTarget.getColorTextureView(),
                            Optional.empty(),
                            mainTarget.hasDepth() ? mainTarget.getDepthTextureView() : null,
                            OptionalDouble.empty())) {
                        prepared.drawFromBuffer(info, renderPass);
                    }
                }
            });
        }
    }

    private static void withCameraModelView(Runnable action) {
        var modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        try {
            // Set, do not multiply, so callbacks that already carry camera rotation do not apply it twice.
            modelView.set(Minecraft.getInstance().gameRenderer.gameRenderState()
                    .levelRenderState.cameraRenderState.viewRotationMatrix);
            action.run();
        } finally {
            modelView.popMatrix();
        }
    }
}
