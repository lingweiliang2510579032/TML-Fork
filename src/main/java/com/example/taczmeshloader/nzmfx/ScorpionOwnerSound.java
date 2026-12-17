package com.example.taczmeshloader.nzmfx;
import net.minecraft.client.resources.sounds.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;

/** Positional mono transport follows only its owning remote player. */
final class ScorpionOwnerSound extends SimpleSoundInstance implements TickableSoundInstance {
    private final Player owner;
    private boolean stopped;
    ScorpionOwnerSound(String media,double gain,double pitch,Player owner){
        super(ResourceLocation.parse(media),SoundSource.PLAYERS,(float)gain,(float)pitch,RandomSource.create(),false,0,
            SoundInstance.Attenuation.LINEAR,owner.getX(),owner.getEyeY(),owner.getZ(),false);
        this.owner=owner;
    }
    @Override public void tick(){if(!owner.isAlive()||owner.isRemoved())stopped=true;else{x=owner.getX();y=owner.getEyeY();z=owner.getZ();}}
    @Override public boolean isStopped(){return stopped;}
}
