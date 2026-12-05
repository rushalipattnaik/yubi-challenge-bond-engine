package com.yubi.bond.testkit;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;

/** Discovers {@link Test} methods by reflection and runs them in a deterministic (alphabetical) order. */
public final class TestRunner {
    private TestRunner() { }

    private static final String[] CLASSES = {
        "com.yubi.bond.ConventionsTest", "com.yubi.bond.PricingTest",
        "com.yubi.bond.InvariantsTest", "com.yubi.bond.EdgeCasesTest"};

    /** Runs everything; returns {passed, failed}. Failures are printed. */
    public static int[] runAll() {
        int passed = 0, failed = 0;
        for (String cn : CLASSES) {
            Class<?> cls;
            try {
                cls = Class.forName(cn);
            } catch (ClassNotFoundException e) {
                System.out.println("  MISSING test class " + cn);
                failed++;
                continue;
            }
            Method[] ms = Arrays.stream(cls.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(Test.class))
                    .sorted(Comparator.comparing(Method::getName)).toArray(Method[]::new);
            for (Method m : ms) {
                try {
                    Object inst = cls.getDeclaredConstructor().newInstance();
                    m.setAccessible(true);
                    m.invoke(inst);
                    passed++;
                } catch (InvocationTargetException e) {
                    failed++;
                    System.out.println("  FAIL " + cls.getSimpleName() + "." + m.getName() + ": " + e.getCause());
                    StackTraceElement[] st = e.getCause().getStackTrace();
                    for (int i = 0; i < Math.min(4, st.length); i++) System.out.println("        at " + st[i]);
                } catch (ReflectiveOperationException e) {
                    failed++;
                    System.out.println("  ERROR " + cls.getSimpleName() + "." + m.getName() + ": " + e);
                }
            }
        }
        return new int[]{passed, failed};
    }

    public static void main(String[] args) {
        int[] r = runAll();
        System.out.println(r[0] + " passed, " + r[1] + " failed");
        System.exit(r[1] == 0 ? 0 : 1);
    }
}
