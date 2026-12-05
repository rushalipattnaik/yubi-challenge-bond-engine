package com.yubi.bond.testkit;

import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Seeded property-based testing (deterministic by construction): a fixed seed drives the
 * generator, so every run executes exactly the same examples. A failure reports seed, example index and case.
 */
public final class Prop {
    private Prop() { }

    public static <T> void forAll(String name, long seed, int examples, Function<Random, T> gen, Consumer<T> property) {
        Random rng = new Random(seed);
        for (int i = 0; i < examples; i++) {
            T c = gen.apply(rng);
            try {
                property.accept(c);
            } catch (Throwable e) {
                throw new AssertionError("Property '" + name + "' falsified (seed=" + seed + ", example #" + i + "): " + c
                        + "\n    cause: " + e, e);
            }
        }
    }
}
