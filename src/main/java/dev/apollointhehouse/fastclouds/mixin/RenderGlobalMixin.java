package dev.apollointhehouse.fastclouds.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.render.RenderGlobal;
import net.minecraft.client.render.TextureManager;
import net.minecraft.client.render.camera.ICamera;
import net.minecraft.client.render.renderer.Shaders;
import net.minecraft.client.render.tessellator.RenderBuffer;
import net.minecraft.client.render.tessellator.TessellatorShader;
import net.minecraft.client.world.WorldClient;
import org.lwjgl.opengl.GL41;
import org.spongepowered.asm.mixin.*;
import net.minecraft.client.render.renderer.BlendFactor;
import net.minecraft.client.render.renderer.GLRenderer;
import net.minecraft.client.render.renderer.State;
import net.minecraft.client.render.worldtype.WorldTypeFX;
import net.minecraft.client.render.worldtype.WorldTypeFXDispatcher;
import net.minecraft.client.option.GameSettings;
import net.minecraft.core.util.helper.MathHelper;
import org.joml.Vector3fc;

@Mixin(RenderGlobal.class)
public abstract class RenderGlobalMixin {

	@Shadow private float lastCloudOffsetX;
	@Shadow private float lastCloudOffsetZ;
	@Shadow private float cloudOffsetX;
	@Shadow private float cloudOffsetZ;
	@Final @Shadow private Minecraft mc;
	@Shadow private WorldClient world;
	@Final @Shadow private TextureManager textureManager;

	@Shadow
	protected abstract float getCloudHeightModifier();

	@Unique private RenderBuffer cloudBuffer;
	@Unique private int cachedRadius = -1;
	@Unique private float cachedRed = Float.NaN;
	@Unique private float cachedGreen = Float.NaN;
	@Unique private float cachedBlue = Float.NaN;
	@Unique private static final float COLOR_STEP = 0.01F;

	/**
	 * @author Apollointhehouse
	 * @reason Optimizes cloud meshing
	 */
	@Overwrite
	public void renderCloudsFancy(float partialTick) {
		GLRenderer.pushFrame();
		GLRenderer.setLightmapCoord2i(15, 15);
		assert this.mc.currentWorld != null;
		WorldTypeFX worldTypeFX = WorldTypeFXDispatcher.getInstance().getDispatch(this.mc.currentWorld.getWorldType());
		this.mc.renderer.beginRenderClouds(partialTick);
		float celestialAngle = world.getCelestialAngle(partialTick);
		float[] sunriseColor = worldTypeFX.getSunriseColor(celestialAngle, partialTick);
		float rSun = 0.0F;
		float gSun = 0.0F;
		float bSun = 0.0F;
		float aSun = 0.0F;
		if (sunriseColor != null) {
			rSun = sunriseColor[0];
			gSun = sunriseColor[1];
			bSun = sunriseColor[2];
			aSun = sunriseColor[3] / 2.0F;
		}

		Vector3fc dimensionColor = world.getDimensionColor(this.mc.activeCamera, partialTick);
		float rDim = dimensionColor.x();
		float gDim = dimensionColor.y();
		float bDim = dimensionColor.z();

		GLRenderer.disableState(State.CULL_FACE);

		float cameraY = (float)this.mc.activeCamera.getY(partialTick);

		float modelScale = 12.0F;
		float deltaHeight = 4.0F;
		ICamera camera = mc.activeCamera;

		double xo = (camera.getX(partialTick) + (lastCloudOffsetX + (cloudOffsetX - lastCloudOffsetX) * partialTick) * 0.03F) / modelScale;
		double zo = (camera.getZ(partialTick) + (lastCloudOffsetZ + (cloudOffsetZ - lastCloudOffsetZ) * partialTick) * 0.03F) / modelScale + 0.33;
		float cloudMinY = worldTypeFX.getCloudHeight(this.world) - cameraY + 0.33F + getCloudHeightModifier();
		int xOffs = MathHelper.floor(xo / 2048.0);
		int zOffs = MathHelper.floor(zo / 2048.0);
		xo -= xOffs * 2048;
		zo -= zOffs * 2048;

		boolean noBFCMode = cloudMinY > -deltaHeight - 1.0F && cloudMinY <= deltaHeight + 1.0F;

		if (noBFCMode) {
			GLRenderer.disableState(State.CULL_FACE);
		} else {
			GLRenderer.enableState(State.CULL_FACE);
		}

		this.textureManager.loadTexture("/assets/minecraft/textures/environment/clouds.png").bind();
		GLRenderer.enableState(State.BLEND);
		GLRenderer.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
		float scale = 0.00390625F;

		float xOffset = (float)xo;
		float zOffset = (float)zo;

		byte radius = (byte)Math.max(1.0F, 3.0F * GameSettings.CLOUD_RENDER_DISTANCE.value);
		float red = rDim + (rSun - rDim) * aSun;
		float green = gDim + (gSun - gDim) * aSun;
		float blue = bDim + (bSun - bDim) * aSun;

		boolean needsRebuild = this.cloudBuffer == null
			|| radius != cachedRadius
			|| Math.abs(red - cachedRed) >= COLOR_STEP
			|| Math.abs(green - cachedGreen) >= COLOR_STEP
			|| Math.abs(blue - cachedBlue) >= COLOR_STEP;

		if (needsRebuild) {
			if (cloudBuffer != null) {
				cloudBuffer.delete();
			}
			cloudBuffer = meshClouds(
				red, green, blue,
				deltaHeight,
				scale,
				radius
			);
			cachedRadius = radius;
			cachedRed = red;
			cachedGreen = green;
			cachedBlue = blue;
		} else {
			GLRenderer.modelM4f()
				.translate(0.0F, cloudMinY, 0.0F)
				.scale(modelScale, 1.0F, modelScale);
		}

		GLRenderer.setShader(Shaders.CLOUDS);
		GLRenderer.globalSetUniforms(Shaders.CLOUDS);

		GLRenderer.getShader().uniformFloat("xOffset", xOffset);
		GLRenderer.getShader().uniformFloat("zOffset", zOffset);

		GLRenderer.setColorMask(false, false, false, true);
		GLRenderer.render(this.cloudBuffer);
		GLRenderer.setColorMask(true, true, true, true);

		GLRenderer.render(this.cloudBuffer);

		GLRenderer.popFrame();
		this.mc.renderer.endRenderClouds(partialTick);
	}

	@Unique
	private RenderBuffer meshClouds(
		float red, float green, float blue,
		float deltaHeight,
		float scale,
		byte radius
	) {
		TessellatorShader tessellator = GLRenderer.getTessellator();

		float e = 9.765625E-4F;
		tessellator.startDrawingQuads();
		float width = (radius * 2 + 2) * 8;
		float scaledX = (-radius - 1) * 8;
		float scaledZ = (-radius - 1) * 8;
		float adjustedX = scaledX;
		float adjustedZ = scaledZ;

		float localMinY = 0.0F;

		// Bottom faces
		tessellator.setColor4f(red * 0.7F, green * 0.7F, blue * 0.7F, 0.8F);
		tessellator.setNormal(0.0F, -1.0F, 0.0F);
		tessellator.addVertexWithUV(adjustedX + 0.0F, localMinY + 0.0F, adjustedZ + 0.0F, (scaledX + 0.0F) * scale + 0.0F, (scaledZ + 0.0F) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + width, localMinY + 0.0F, adjustedZ + 0.0F, (scaledX + width) * scale + 0.0F, (scaledZ + 0.0F) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + width, localMinY + 0.0F, adjustedZ + width, (scaledX + width) * scale + 0.0F, (scaledZ + width) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + 0.0F, localMinY + 0.0F, adjustedZ + width, (scaledX + 0.0F) * scale + 0.0F, (scaledZ + width) * scale + 0.0F);

		// Top faces
		tessellator.setColor4f(red, green, blue, 0.8F);
		tessellator.setNormal(0.0F, 1.0F, 0.0F);
		tessellator.addVertexWithUV(adjustedX + 0.0F, deltaHeight - e, adjustedZ + 0.0F, (scaledX + 0.0F) * scale + 0.0F, (scaledZ + 0.0F) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + 0.0F, deltaHeight - e, adjustedZ + width, (scaledX + 0.0F) * scale + 0.0F, (scaledZ + width) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + width, deltaHeight - e, adjustedZ + width, (scaledX + width) * scale + 0.0F, (scaledZ + width) * scale + 0.0F);
		tessellator.addVertexWithUV(adjustedX + width, deltaHeight - e, adjustedZ + 0.0F, (scaledX + width) * scale + 0.0F, (scaledZ + 0.0F) * scale + 0.0F);

		// Side faces
		for (int x = -radius - 1; x <= radius + 1; x++) {
			for (int z = -radius - 1; z <= radius + 1; z++) {
				scaledZ = x * 8;
				adjustedX = z * 8;
				adjustedZ = scaledZ;

				float cloudZ = adjustedX;

				tessellator.setColor4f(red * 0.9F, green * 0.9F, blue * 0.9F, 0.8F);
				if (x > -1) {
					tessellator.setNormal(-1.0F, 0.0F, 0.0F);
					for (int delta = 0; delta < 8; delta++) {
						float u = (scaledZ + delta + 0.5F) * scale;
						tessellator.addVertexWithUV(adjustedZ + delta, localMinY, cloudZ, u, (adjustedX + 0.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta, localMinY, cloudZ + 8.0F, u, (adjustedX + 8.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta, deltaHeight, cloudZ + 8.0F, u, (adjustedX + 8.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta, deltaHeight, cloudZ, u, (adjustedX + 0.0F) * scale);
					}
				}

				if (x <= 1) {
					tessellator.setNormal(1.0F, 0.0F, 0.0F);
					for (int delta = 0; delta < 8; delta++) {
						float u = (scaledZ + delta + 0.5F) * scale;
						tessellator.addVertexWithUV(adjustedZ + delta + 1.0F - e, localMinY, cloudZ + 0.0F, u, (adjustedX + 0.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta + 1.0F - e, deltaHeight, cloudZ + 0.0F, u, (adjustedX + 0.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta + 1.0F - e, deltaHeight, cloudZ + 8.0F, u, (adjustedX + 8.0F) * scale);
						tessellator.addVertexWithUV(adjustedZ + delta + 1.0F - e, localMinY, cloudZ + 8.0F, u, (adjustedX + 8.0F) * scale);
					}
				}

				tessellator.setColor4f(red * 0.8F, green * 0.8F, blue * 0.8F, 0.8F);
				tessellator.setNormal(0.0F, 0.0F, -1.0F);
				if (z > -1) {
					for (int s = 0; s < 8; s++) {
						float v = (adjustedX + s + 0.5F) * scale;
						tessellator.addVertexWithUV(adjustedZ + 0.0F, localMinY, cloudZ + s + 0.0F, (scaledZ + 0.0F) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 0.0F, deltaHeight, cloudZ + s + 0.0F, (scaledZ + 0.0F) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 8.0F, deltaHeight, cloudZ + s + 0.0F, (scaledZ + 8.0F) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 8.0F, localMinY, cloudZ + s + 0.0F, (scaledZ + 8.0F) * scale, v);
					}
				}

				tessellator.setNormal(0.0F, 0.0F, 1.0F);
				if (z <= 1) {
					for (int delta = 0; delta < 8; delta++) {
						float v = (adjustedX + delta + 0.5F) * scale;
						tessellator.addVertexWithUV(adjustedZ + 0.0, localMinY, cloudZ + delta + 1.0 - e, (scaledZ + 0.0) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 8.0F, localMinY, cloudZ + delta + 1.0 - e, (scaledZ + 8.0F) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 8.0F, deltaHeight, cloudZ + delta + 1.0 - e, (scaledZ + 8.0F) * scale, v);
						tessellator.addVertexWithUV(adjustedZ + 0.0, deltaHeight, cloudZ + delta + 1.0 - e, (scaledZ + 0.0) * scale, v);
					}
				}
			}
		}

		return tessellator.record(GL41.glGenVertexArrays(), GL41.glGenBuffers());
	}
}
