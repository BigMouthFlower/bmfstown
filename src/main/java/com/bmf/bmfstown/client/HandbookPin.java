package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.UUID;

/**
 * One small, client-only preference per player and save directory / server address.
 * Neither the account, the local path nor the server address is written in plain text.
 * A missing town in a membership-filtered reply is NOT proof of deletion.
 */
final class HandbookPin {
    private Path file;
    private UUID home;
    private UUID deleting;
    private long deleteUntil;

    void reset() {
        file = null;
        home = null;
        deleting = null;
    }

    @Nullable UUID get(Minecraft mc) {
        if (file == null && mc.player != null) {
            String origin;
            if (mc.getSingleplayerServer() != null) {
                origin = "save:" + mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT)
                        .toAbsolutePath().normalize();
            } else if (mc.getCurrentServer() != null) {
                origin = "server:" + mc.getCurrentServer().ip.trim().toLowerCase(Locale.ROOT);
            } else {
                return null; // Connection is not identified yet: never use a global default.
            }
            String scope = mc.player.getUUID() + "\n" + origin;
            file = mc.gameDirectory.toPath().resolve("config/bmfstown/handbook")
                    .resolve(UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8)) + ".txt");
            try {
                if (Files.isRegularFile(file) && Files.size(file) <= 80) {
                    home = UUID.fromString(Files.readString(file).trim());
                }
            } catch (IOException | IllegalArgumentException e) {
                BmfTown.LOGGER.warn("Cannot read town bookmark", e);
            }
        }
        return home;
    }

    boolean save(Minecraft mc, @Nullable UUID value) {
        get(mc);
        if (file == null) return false;
        try {
            if (value == null) {
                Files.deleteIfExists(file);
            } else {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(tmp, value.toString());
                try {
                    Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            home = value;
            deleting = null;
            return true;
        } catch (IOException e) {
            BmfTown.LOGGER.warn("Cannot save town bookmark", e);
            return false;
        }
    }

    void deleting(UUID id) {
        deleting = id;
        deleteUntil = net.minecraft.Util.getMillis() + 10_000;
    }

    void synced(Minecraft mc, java.util.List<TownHandbookClient.TownView> towns) {
        UUID pending = deleting;
        deleting = null;
        if (pending != null && net.minecraft.Util.getMillis() < deleteUntil && pending.equals(get(mc))
                && towns.stream().noneMatch(town -> town.id().equals(pending))) {
            save(mc, null);
        }
    }
}
