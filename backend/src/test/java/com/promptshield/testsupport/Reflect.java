package com.promptshield.testsupport;

import java.lang.reflect.Field;

/**
 * Tiny test helper. The production classes use @Autowired *field* injection
 * (private fields, no constructor), so in plain unit tests we set those fields
 * by reflection instead of starting a whole Spring context.
 */
public final class Reflect {

    private Reflect() {}

    public static void set(Object target, String fieldName, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                "Could not set field '" + fieldName + "' on " + target.getClass().getName(), e);
        }
    }
}
