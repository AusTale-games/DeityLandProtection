package group.austale.deitylandprotection;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import com.hypixel.hytale.protocol.packets.worldmap.MapMarker;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.map.WorldMap;
import com.hypixel.hytale.server.core.universe.world.worldmap.IWorldMap;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapSettings;
import com.hypixel.hytale.server.core.universe.world.worldmap.provider.chunk.ChunkWorldMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javax.annotation.Nonnull;

public final class ClaimChunkWorldMap
implements IWorldMap {
    public static final ClaimChunkWorldMap INSTANCE = new ClaimChunkWorldMap();
    private static final int BORDER_BLOCKS = 2;
    private static final int OUTLANDER_PURPLE = 0xA020F0;
    private static final int FIRE_ORANGE = 0xFF7A1A;
    /** A map tile covers one chunk column; the sampling below maps every pixel into this many blocks. */
    private static final int TILE_BLOCKS = ChunkUtil.SIZE;
    /** The widest palette index a tile can use is 16 bits. */
    private static final int MAX_PALETTE_SIZE = 1 << 16;

    private ClaimChunkWorldMap() {
    }

    public WorldMapSettings getWorldMapSettings() {
        return ChunkWorldMap.INSTANCE.getWorldMapSettings();
    }

    @Nonnull
    public CompletableFuture<WorldMap> generate(World world, int imageWidth, int imageHeight, @Nonnull LongSet chunksToGenerate) {
        return ChunkWorldMap.INSTANCE.generate(world, imageWidth, imageHeight, chunksToGenerate).thenApplyAsync(worldMap -> {
            DeityLandProtectionPlugin plugin = DeityLandProtectionPlugin.getInstance();
            ClaimStore claimStore = plugin == null ? null : plugin.getClaimStore();
            if (plugin == null || claimStore == null || !plugin.isMapClaimVisualEnabled()) {
                return worldMap;
            }
            LongIterator iter = chunksToGenerate.iterator();
            while (iter.hasNext()) {
                long index = iter.nextLong();
                MapImage image = (MapImage)worldMap.getChunks().get(index);
                if (image == null || image.palette == null || image.packedIndices == null) continue;
                int chunkX = ChunkUtil.xOfChunkIndex((long)index);
                int chunkZ = ChunkUtil.zOfChunkIndex((long)index);
                int minBlockX = ChunkUtil.minBlock((int)chunkX);
                int minBlockZ = ChunkUtil.minBlock((int)chunkZ);
                // Most tiles are nowhere near a claim. Leave those exactly as the engine made them
                // instead of decoding and re-encoding every pixel on the world thread.
                if (!claimStore.anyClaimRadiusOverlaps(minBlockX, minBlockZ, minBlockX + TILE_BLOCKS - 1, minBlockZ + TILE_BLOCKS - 1)) continue;
                int w = image.width;
                int h = image.height;
                int sampleWidth = Math.min(32, w);
                int sampleHeight = Math.min(32, h);
                int blockStepX = Math.max(1, 32 / w);
                int blockStepZ = Math.max(1, 32 / h);
                float imageToSampleRatioWidth = (float)sampleWidth / (float)w;
                float imageToSampleRatioHeight = (float)sampleHeight / (float)h;
                int pixelCount = w * h;
                int[] buf = new int[pixelCount];
                for (int px = 0; px < pixelCount; ++px) {
                    buf[px] = ClaimChunkWorldMap.readPackedArgbFromMapImage(image, px);
                }
                boolean overlaid = false;
                for (int y = 0; y < h; ++y) {
                    int sampleZ = Math.min((int)((float)y * imageToSampleRatioHeight), sampleHeight - 1);
                    int zInChunk = sampleZ * blockStepZ;
                    int worldZ = minBlockZ + zInChunk;
                    for (int x = 0; x < w; ++x) {
                        UUID owner;
                        int sampleX = Math.min((int)((float)x * imageToSampleRatioWidth), sampleWidth - 1);
                        int xInChunk = sampleX * blockStepX;
                        int worldX = minBlockX + xInChunk;
                        Claim found = claimStore.findClaimAt(worldX, worldZ);
                        if (found == null || (owner = found.getOwner()) == null) continue;
                        int overlayColor = ClaimChunkWorldMap.colorForClaim(plugin, found, owner);
                        int overlayR = overlayColor >> 16 & 0xFF;
                        int overlayG = overlayColor >> 8 & 0xFF;
                        int overlayB = overlayColor & 0xFF;
                        boolean border = ClaimChunkWorldMap.isBorderCell(claimStore, found, worldX, worldZ);
                        float alpha = border ? 0.75f : 0.4f;
                        int px = y * w + x;
                        int packed = buf[px];
                        int baseR = packed >> 24 & 0xFF;
                        int baseG = packed >> 16 & 0xFF;
                        int baseB = packed >> 8 & 0xFF;
                        int outR = (int)((float)baseR * (1.0f - alpha) + (float)overlayR * alpha);
                        int outG = (int)((float)baseG * (1.0f - alpha) + (float)overlayG * alpha);
                        int outB = (int)((float)baseB * (1.0f - alpha) + (float)overlayB * alpha);
                        buf[px] = (outR & 0xFF) << 24 | (outG & 0xFF) << 16 | (outB & 0xFF) << 8 | 0xFF;
                        overlaid = true;
                    }
                }
                if (overlaid) {
                    worldMap.getChunks().put(index, ClaimChunkWorldMap.rebuildMapImageFromPackedPixels(w, h, buf));
                }
            }
            return worldMap;
        }, (Executor)world);
    }

    @Nonnull
    public CompletableFuture<Map<String, MapMarker>> generatePointsOfInterest(World world) {
        return CompletableFuture.completedFuture(Collections.emptyMap());
    }

    private static int readPaletteIndex(MapImage image, int pixelIndex) {
        int bpp = image.bitsPerIndex & 0xFF;
        if (bpp <= 0) {
            bpp = 8;
        }
        int startBit = pixelIndex * bpp;
        byte[] packed = image.packedIndices;
        if (packed == null) {
            return 0;
        }
        int result = 0;
        for (int i = 0; i < bpp; ++i) {
            int absBit = startBit + i;
            int bi = absBit >>> 3;
            if (bi >= packed.length) {
                return 0;
            }
            int bit = (packed[bi] >>> (absBit & 7)) & 1;
            result |= (bit << i);
        }
        return result;
    }

    private static int readPackedArgbFromMapImage(MapImage image, int pixelIndex) {
        int idx = ClaimChunkWorldMap.readPaletteIndex(image, pixelIndex);
        if (image.palette == null || idx < 0 || idx >= image.palette.length) {
            return 0;
        }
        return image.palette[idx];
    }

    /**
     * Rounds each colour channel to the nearest multiple of 8, the same reduction the engine's own
     * tile builder uses. Only needed if a tile ever exceeds {@link #MAX_PALETTE_SIZE} colours.
     */
    private static int quantizePackedPixel(int packed) {
        int r = ClaimChunkWorldMap.quantizeChannel(packed >>> 24 & 0xFF);
        int g = ClaimChunkWorldMap.quantizeChannel(packed >> 16 & 0xFF);
        int b = ClaimChunkWorldMap.quantizeChannel(packed >> 8 & 0xFF);
        return r << 24 | g << 16 | b << 8 | 0xFF;
    }

    private static int quantizeChannel(int value) {
        return Math.min(255, (value + 4) / 8 * 8);
    }

    /** The index widths the engine's tile builder emits (see ImageBuilder.calculateBitsRequired). */
    private static int bitsForPaletteSize(int paletteSize) {
        if (paletteSize <= 16) {
            return 4;
        }
        if (paletteSize <= 256) {
            return 8;
        }
        if (paletteSize <= 4096) {
            return 12;
        }
        return 16;
    }

    /**
     * Assigns each distinct colour an index in first-seen order.
     *
     * @return false if the pixels hold more colours than a tile's palette can carry
     */
    private static boolean indexColors(int[] pixels, Int2IntOpenHashMap colorToIndex, IntArrayList palette) {
        colorToIndex.clear();
        palette.clear();
        for (int c : pixels) {
            if (colorToIndex.containsKey(c)) continue;
            if (palette.size() >= MAX_PALETTE_SIZE) {
                return false;
            }
            colorToIndex.put(c, palette.size());
            palette.add(c);
        }
        return true;
    }

    private static MapImage rebuildMapImageFromPackedPixels(int width, int height, int[] pixels) {
        Int2IntOpenHashMap colorToIndex = new Int2IntOpenHashMap();
        IntArrayList paletteColors = new IntArrayList();
        // Blending the claim colour over a tile can push it past 256 colours. That is fine: tiles
        // may use 12- or 16-bit indices, so the colours are kept exactly rather than reduced.
        if (!ClaimChunkWorldMap.indexColors(pixels, colorToIndex, paletteColors)) {
            for (int i = 0; i < pixels.length; ++i) {
                pixels[i] = ClaimChunkWorldMap.quantizePackedPixel(pixels[i]);
            }
            ClaimChunkWorldMap.indexColors(pixels, colorToIndex, paletteColors);
        }
        int[] palette = paletteColors.toIntArray();
        int bpp = ClaimChunkWorldMap.bitsForPaletteSize(palette.length);
        int numPixels = width * height;
        int totalBits = numPixels * bpp;
        int numBytes = (totalBits + 7) >>> 3;
        byte[] packedOut = new byte[numBytes];
        for (int px = 0; px < numPixels; ++px) {
            int idx = colorToIndex.get(pixels[px]);
            int startBit = px * bpp;
            for (int i = 0; i < bpp; ++i) {
                if ((idx & (1 << i)) == 0) continue;
                int absBit = startBit + i;
                packedOut[absBit >>> 3] = (byte)(packedOut[absBit >>> 3] | (byte)(1 << (absBit & 7)));
            }
        }
        MapImage out = new MapImage();
        out.width = width;
        out.height = height;
        out.palette = palette;
        out.bitsPerIndex = (byte)bpp;
        out.packedIndices = packedOut;
        return out;
    }

    private static boolean isBorderCell(ClaimStore claimStore, Claim claim, int worldX, int worldZ) {
        if (claimStore == null || claim == null) {
            return false;
        }
        return !ClaimChunkWorldMap.isSameClaim(claimStore.findClaimAt(worldX - 1, worldZ), claim) || !ClaimChunkWorldMap.isSameClaim(claimStore.findClaimAt(worldX + 1, worldZ), claim) || !ClaimChunkWorldMap.isSameClaim(claimStore.findClaimAt(worldX, worldZ - 1), claim) || !ClaimChunkWorldMap.isSameClaim(claimStore.findClaimAt(worldX, worldZ + 1), claim);
    }

    private static boolean isSameClaim(Claim a, Claim b) {
        return a != null && b != null && a.getCenterX() == b.getCenterX() && a.getCenterZ() == b.getCenterZ();
    }

    private static int colorForClaim(DeityLandProtectionPlugin plugin, Claim claim, UUID owner) {
        if (plugin != null && claim != null && plugin.isFireClaimItemId(claim.getDeityItemId())) {
            return FIRE_ORANGE;
        }
        if (plugin != null && claim != null && plugin.isOutlanderClaimItemId(claim.getDeityItemId())) {
            return OUTLANDER_PURPLE;
        }
        return ClaimChunkWorldMap.colorForOwner(owner);
    }

    private static int colorForOwner(UUID owner) {
        int h = owner.hashCode();
        float hue = (float)(h & 0xFFFF) / 65535.0f;
        float saturation = 0.7f;
        float value = 0.95f;
        return ClaimChunkWorldMap.hsvToRgb(hue, saturation, value);
    }

    private static int hsvToRgb(float h, float s, float v) {
        float g;
        float r;
        float hh = h % 1.0f * 6.0f;
        int i = (int)Math.floor(hh);
        float f = hh - (float)i;
        float p = v * (1.0f - s);
        float q = v * (1.0f - s * f);
        float t = v * (1.0f - s * (1.0f - f));
        float b = switch (i) {
            case 0 -> {
                r = v;
                g = t;
                yield p;
            }
            case 1 -> {
                r = q;
                g = v;
                yield p;
            }
            case 2 -> {
                r = p;
                g = v;
                yield t;
            }
            case 3 -> {
                r = p;
                g = q;
                yield v;
            }
            case 4 -> {
                r = t;
                g = p;
                yield v;
            }
            default -> {
                r = v;
                g = p;
                yield q;
            }
        };
        int ir = Math.round(r * 255.0f);
        int ig = Math.round(g * 255.0f);
        int ib = Math.round(b * 255.0f);
        return (ir & 0xFF) << 16 | (ig & 0xFF) << 8 | ib & 0xFF;
    }
}



