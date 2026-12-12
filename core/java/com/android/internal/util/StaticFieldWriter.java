/*
 * SPDX-FileCopyrightText: Neoteric OS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import sun.misc.Unsafe;

/**
 * Writes static int and object fields, including final fields on ART. Reflection is preferred;
 * ART's field offset is used when reflection rejects a final-field write.
 *
 * @hide
 */
public final class StaticFieldWriter {

    private StaticFieldWriter() {}

    /** Sets {@code clazz.name}; int fields take an Integer, object fields a matching value or null. */
    public static void set(Class<?> clazz, String name, Object value)
            throws ReflectiveOperationException {
        Field field = clazz.getDeclaredField(name);
        Class<?> type = field.getType();
        if (!Modifier.isStatic(field.getModifiers())
                || (type.isPrimitive() && type != Integer.TYPE)) {
            throw new IllegalArgumentException("Expected a static int or object field: " + field);
        }
        if ((type == Integer.TYPE && !(value instanceof Integer))
                || (!type.isPrimitive() && value != null && !type.isInstance(value))) {
            throw new IllegalArgumentException("Wrong value type for field: " + field);
        }

        field.setAccessible(true);
        try {
            field.set(null, value);
            return;
        } catch (IllegalAccessException e) {
            if (!Modifier.isFinal(field.getModifiers())) {
                throw e;
            }
        }

        // shortcut: ART's private Field.offset layout; revalidate after ART updates.
        Field offsetField = Field.class.getDeclaredField("offset");
        offsetField.setAccessible(true);
        long offset = offsetField.getInt(field);
        if (offset <= 0) {
            throw new IllegalStateException("Unsupported static field offset: " + offset);
        }
        Unsafe unsafe = Unsafe.getUnsafe();
        if (type == Integer.TYPE) {
            unsafe.putInt(clazz, offset, (Integer) value);
        } else {
            unsafe.putObject(clazz, offset, value);
        }
    }
}
