package io.github.brooswitminecraft.dynamicfoliage.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.brooswitminecraft.dynamicfoliage.DynamicFoliage;
import io.github.brooswitminecraft.dynamicfoliage.litter.LeafLitter;
import io.github.brooswitminecraft.dynamicfoliage.litter.LeafLitterParcel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = DynamicFoliage.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class LeafLitterRenderer extends EntityRenderer<LeafLitterParcel> {
    private LeafLitterRenderer(EntityRendererProvider.Context context) { super(context); }
    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(LeafLitter.PARCEL.get(), LeafLitterRenderer::new);
    }
    @Override public ResourceLocation getTextureLocation(LeafLitterParcel parcel) { return TextureAtlas.LOCATION_BLOCKS; }
    @Override public void render(LeafLitterParcel parcel, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (parcel.look().isAir()) return;
        pose.pushPose();
        pose.translate(-0.23, 0.04, -0.23);
        pose.scale(0.46F, 0.46F, 0.46F);
        Minecraft.getInstance().getBlockRenderer().renderSingleBlock(parcel.look(), pose, buffers, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
        super.render(parcel, yaw, partial, pose, buffers, light);
    }
}
