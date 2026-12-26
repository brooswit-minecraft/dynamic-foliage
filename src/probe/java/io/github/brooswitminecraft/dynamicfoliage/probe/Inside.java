package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * What Dynamic Foliage says about its own work in the last tick; empty when it is absent or switched off. Can also
 * tell it that a chunk left or changed, for what Sable 2.0.7 never does by itself.
 */
final class Inside {
    private static final String DRAG = "io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag";
    private static final Method DESCRIBE = find("describe", ServerLevel.class);
    private static final Method UNLOADED = find("chunkUnloaded", LevelChunk.class);
    private static final Method CHANGED = find("blockChanged", LevelChunk.class, int.class);

    private Inside() {
    }

    private static Method find(final String name, final Class<?>... arguments) {
        try {
            return Class.forName(DRAG).getMethod(name, arguments);
        } catch (final ClassNotFoundException absent) {
            return null;
        } catch (final NoSuchMethodException renamed) {
            throw new IllegalStateException(renamed);
        }
    }

    static void unloaded(final LevelChunk chunk) {
        call(UNLOADED, chunk);
    }

    static void changed(final LevelChunk chunk, final int y) {
        call(CHANGED, chunk, y);
    }

    private static Object call(final Method method, final Object... arguments) {
        try {
            return method == null ? null : method.invoke(null, arguments);
        } catch (final ReflectiveOperationException broken) {
            throw new IllegalStateException(broken);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Integer> describe(final ServerLevel level) {
        final Object figures = call(DESCRIBE, level);
        return figures == null ? Map.of() : (Map<String, Integer>) figures;
    }

    static String json(final Map<String, Integer> figures) {
        return figures.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + e.getValue()).collect(Collectors.joining(",", "{", "}"));
    }
}
