package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;

/** What Dynamic Foliage says about its own work in the last tick. Empty when it is absent or switched off. */
final class Inside {
    private static final Method DESCRIBE = find();

    private Inside() {
    }

    private static Method find() {
        try {
            return Class.forName("io.github.brooswitminecraft.dynamicfoliage.sable.FoliageDrag").getMethod("describe", ServerLevel.class);
        } catch (final ReflectiveOperationException absent) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Integer> describe(final ServerLevel level) {
        try {
            return DESCRIBE == null ? Map.of() : (Map<String, Integer>) DESCRIBE.invoke(null, level);
        } catch (final ReflectiveOperationException broken) {
            throw new IllegalStateException(broken);
        }
    }

    static String json(final Map<String, Integer> figures) {
        return figures.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + e.getValue()).collect(Collectors.joining(",", "{", "}"));
    }
}
