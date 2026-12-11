package com.flopper.mediacraft.entity;

import com.flopper.mediacraft.block.MonitorBlockEntity;
import com.flopper.mediacraft.village.AdvancedVillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Gold Golem sentinel protecting Advanced Villages. Has half the max health of an Iron Golem
 * (50 HP vs 100 HP), surveys datacenter monitors, and alerts nearby Iron Golems when crimes occur.
 */
public class GoldGolemEntity extends IronGolem {
    private static final double SURVEILLANCE_RADIUS = 72.0;

    @Nullable
    private UUID cachedVillageId;
    private long lastAlertGameTime = -200L;

    public GoldGolemEntity(EntityType<? extends GoldGolemEntity> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return IronGolem.createAttributes().add(Attributes.MAX_HEALTH, 50.0);
    }

    @Override
    protected void registerGoals() {
        super.registerGoals();
        this.goalSelector.addGoal(3, new SurveyMonitorGoal(this));
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!stack.is(Items.GOLD_INGOT)) {
            return InteractionResult.PASS;
        }
        float before = this.getHealth();
        if (before >= this.getMaxHealth()) {
            return InteractionResult.PASS;
        }
        this.heal(12.5F);
        float pitch = 1.0F + (this.getRandom().nextFloat() - this.getRandom().nextFloat()) * 0.2F;
        this.playSound(SoundEvents.IRON_GOLEM_REPAIR, 1.0F, pitch);
        stack.consume(1, player);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void aiStep() {
        super.aiStep();
        if (this.level() instanceof ServerLevel serverLevel) {
            AdvancedVillageManager.tickGoldGolem(serverLevel, this);
        }
    }

    @Nullable
    public UUID getCachedVillageId() {
        return cachedVillageId;
    }

    public void setCachedVillageId(@Nullable UUID villageId) {
        this.cachedVillageId = villageId;
    }

    /**
     * Signals all Iron Golems within village range to attack the offending player.
     */
    public void alertIronGolems(ServerLevel level, Player culprit, String crimeLabel) {
        AABB box = this.getBoundingBox().inflate(SURVEILLANCE_RADIUS);
        List<IronGolem> golems = level.getEntitiesOfClass(IronGolem.class, box);
        for (IronGolem golem : golems) {
            if (golem instanceof GoldGolemEntity || golem.isPlayerCreated() || !golem.isAlive()) {
                continue;
            }
            golem.setTarget(culprit);
            golem.setPersistentAngerTarget(EntityReference.of(culprit));
            golem.startPersistentAngerTimer();
        }
        long now = level.getGameTime();
        if (now - this.lastAlertGameTime >= 60L) {
            this.lastAlertGameTime = now;
            level.playSound(null, this.blockPosition(), SoundEvents.BELL_RESONATE, SoundSource.HOSTILE, 1.5F, 1.25F);
            level.playSound(null, culprit.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.HOSTILE, 1.0F, 1.4F);
            level.sendParticles(ParticleTypes.ANGRY_VILLAGER, this.getX(), this.getY() + 2.4, this.getZ(), 10, 0.5, 0.4, 0.5, 0.05);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, culprit.getX(), culprit.getY() + 1.2, culprit.getZ(), 14, 0.4, 0.6, 0.4, 0.1);
            culprit.addEffect(new MobEffectInstance(MobEffects.GLOWING, 300, 0, false, true, true));
        }
    }

    /**
     * Periodically navigates near datacenter monitors to inspect village feeds.
     */
    private static class SurveyMonitorGoal extends Goal {
        private final GoldGolemEntity golem;
        @Nullable
        private BlockPos targetMonitorPos;
        private int inspectTicks;
        private int cooldownTicks;

        SurveyMonitorGoal(GoldGolemEntity golem) {
            this.golem = golem;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (this.golem.getTarget() != null || !(this.golem.level() instanceof ServerLevel serverLevel)) {
                return false;
            }
            if (this.cooldownTicks > 0) {
                this.cooldownTicks--;
                return false;
            }
            this.targetMonitorPos = findNearbyMonitor(serverLevel, this.golem.blockPosition());
            return this.targetMonitorPos != null;
        }

        @Override
        public boolean canContinueToUse() {
            return this.targetMonitorPos != null && this.golem.getTarget() == null && this.inspectTicks < 100;
        }

        @Override
        public void start() {
            this.inspectTicks = 0;
            if (this.targetMonitorPos != null) {
                this.golem.getNavigation().moveTo(
                        this.targetMonitorPos.getX() + 0.5,
                        this.targetMonitorPos.getY(),
                        this.targetMonitorPos.getZ() + 0.5,
                        0.75
                );
            }
        }

        @Override
        public void stop() {
            this.targetMonitorPos = null;
            this.cooldownTicks = 80 + this.golem.getRandom().nextInt(120);
        }

        @Override
        public void tick() {
            if (this.targetMonitorPos == null) {
                return;
            }
            this.golem.getLookControl().setLookAt(
                    this.targetMonitorPos.getX() + 0.5,
                    this.targetMonitorPos.getY() + 0.5,
                    this.targetMonitorPos.getZ() + 0.5
            );
            double distSq = this.golem.blockPosition().distSqr(this.targetMonitorPos);
            if (distSq <= 16.0) {
                this.golem.getNavigation().stop();
                this.inspectTicks++;
            } else if (this.golem.getNavigation().isDone()) {
                this.inspectTicks = 100;
            }
        }

        @Nullable
        private static BlockPos findNearbyMonitor(ServerLevel level, BlockPos origin) {
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            BlockPos best = null;
            double bestDistSq = Double.MAX_VALUE;
            int minX = origin.getX() - 18;
            int maxX = origin.getX() + 18;
            int minY = origin.getY() - 6;
            int maxY = origin.getY() + 10;
            int minZ = origin.getZ() - 18;
            int maxZ = origin.getZ() + 18;
            for (int x = minX; x <= maxX; x += 2) {
                for (int y = minY; y <= maxY; y += 2) {
                    for (int z = minZ; z <= maxZ; z += 2) {
                        cursor.set(x, y, z);
                        if (level.isLoaded(cursor) && level.getBlockEntity(cursor) instanceof MonitorBlockEntity) {
                            double d = cursor.distSqr(origin);
                            if (d < bestDistSq) {
                                bestDistSq = d;
                                best = cursor.immutable();
                            }
                        }
                    }
                }
            }
            return best;
        }
    }
}
