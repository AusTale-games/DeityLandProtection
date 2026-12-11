package group.austale.deitylandprotection;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.event.events.ecs.CraftRecipeEvent;
import com.hypixel.hytale.server.core.inventory.MaterialQuantity;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

public final class CraftSystem
extends EntityEventSystem<EntityStore, CraftRecipeEvent.Pre> {
    private final DeityLandProtectionPlugin plugin;

    public CraftSystem(DeityLandProtectionPlugin plugin) {
        super(CraftRecipeEvent.Pre.class);
        this.plugin = plugin;
    }

    public Query<EntityStore> getQuery() {
        return Query.and((Query[])new Query[]{Player.getComponentType()});
    }

    public void handle(int entityIndex, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, CraftRecipeEvent.Pre event) {
        String outId;
        MaterialQuantity out;
        CraftingRecipe recipe;
        if (event == null) {
            return;
        }
        if (this.plugin.isAllowCrafting()) {
            return;
        }
        try {
            recipe = event.getCraftedRecipe();
        }
        catch (Exception ignored) {
            return;
        }
        if (recipe == null) {
            return;
        }
        try {
            out = recipe.getPrimaryOutput();
        }
        catch (Exception ignored) {
            return;
        }
        if (out == null) {
            return;
        }
        try {
            outId = out.getItemId();
        }
        catch (Exception ignored) {
            return;
        }
        if (!this.plugin.isClaimItemId(outId)) {
            return;
        }
        event.setCancelled(true);
        // Player.sendMessage was removed in Hytale 0.5.1 and Player.getPlayerRef() is marked for
        // removal in 0.8; read the PlayerRef component straight off the entity instead.
        try {
            PlayerRef ref = (PlayerRef)chunk.getComponent(entityIndex, PlayerRef.getComponentType());
            if (ref != null) {
                ref.sendMessage(Message.raw("Crafting DeityLandProtection is disabled on this server"));
            }
        }
        catch (Exception ignored) {
            // best-effort: a missing PlayerRef shouldn't block the cancel.
        }
    }
}



