package com.github.gtexpert.blpc.api.util;

import com.github.gtexpert.blpc.common.chunk.ChunkManagerData;

/**
 * Public claim query utilities for addon authors — thin delegation layer over BLPC's
 * server-side claim storage so callers never reference internal packages directly.
 * <p>
 * Claim data is authoritative on the logical server. Call these methods from server-side
 * code only; the client-side claim cache is not exposed through this API.
 */
public final class ClaimQueryUtil {

    private ClaimQueryUtil() {}

    /**
     * Returns {@code true} when the chunk at the given chunk coordinates is claimed by
     * any player or party in the given dimension.
     *
     * @param chunkX    chunk X coordinate (block X {@code >> 4})
     * @param chunkZ    chunk Z coordinate (block Z {@code >> 4})
     * @param dimension dimension id the chunk belongs to
     */
    public static boolean isClaimed(int chunkX, int chunkZ, int dimension) {
        return ChunkManagerData.getInstance().getClaim(chunkX, chunkZ, dimension) != null;
    }
}
