package com.extream.stream.core;

import com.extream.stream.annotation.StreamColumn;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves and caches {@link StreamColumn} metadata and compiled {@link MethodHandle} getters.
 * Supports dynamic column pruning and reordering requested by the frontend.
 */
public class ColumnMetadataResolver {

    private final Map<Class<?>, List<ResolvedColumn>> cache = new ConcurrentHashMap<>();

    public List<ResolvedColumn> resolveAll(Class<?> rowClass) {
        return cache.computeIfAbsent(rowClass, this::introspect);
    }

    public List<ResolvedColumn> resolveSelected(Class<?> rowClass, List<String> requestedFields) {
        List<ResolvedColumn> all = resolveAll(rowClass);
        if (requestedFields == null || requestedFields.isEmpty()) {
            return all;
        }
        Map<String, ResolvedColumn> byName = new LinkedHashMap<>();
        for (ResolvedColumn col : all) {
            byName.put(col.getFieldName(), col);
        }
        List<ResolvedColumn> selected = new ArrayList<>(requestedFields.size());
        for (String field : requestedFields) {
            ResolvedColumn col = byName.get(field);
            if (col != null) {
                selected.add(col);
            }
        }
        return selected.isEmpty() ? all : selected;
    }

    public List<ColumnMetaDto> describeForFrontend(Class<?> rowClass) {
        return resolveAll(rowClass).stream()
                .map(c -> new ColumnMetaDto(
                        c.getFieldName(),
                        c.getTitle(),
                        c.getWidth(),
                        c.getOrder(),
                        c.isDefaultSelected(),
                        c.getMaskType().name(),
                        c.getAlign()))
                .toList();
    }

    private List<ResolvedColumn> introspect(Class<?> rowClass) {
        List<ResolvedColumn> columns = new ArrayList<>();
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> current = rowClass;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                StreamColumn ann = field.getAnnotation(StreamColumn.class);
                if (ann == null) {
                    continue;
                }
                MethodHandle handle = resolveGetterHandle(lookup, rowClass, field);
                columns.add(new ResolvedColumn(
                        field.getName(),
                        ann.title(),
                        ann.order(),
                        ann.width(),
                        ann.datePattern(),
                        ann.numberStyle(),
                        ann.mask(),
                        ann.defaultSelected(),
                        ann.align(),
                        field.getType(),
                        handle));
            }
            current = current.getSuperclass();
        }
        columns.sort(Comparator.comparingInt(ResolvedColumn::getOrder));
        return List.copyOf(columns);
    }

    private MethodHandle resolveGetterHandle(MethodHandles.Lookup lookup, Class<?> rowClass, Field field) {
        String name = field.getName();
        String capitalized = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        String prefix = (field.getType() == boolean.class) ? "is" : "get";
        try {
            Method getter = rowClass.getMethod(prefix + capitalized);
            return lookup.unreflect(getter);
        } catch (NoSuchMethodException e) {
            try {
                field.setAccessible(true);
                return lookup.unreflectGetter(field);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Cannot access field " + name + " on " + rowClass.getName(), ex);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot unreflect getter for " + name + " on " + rowClass.getName(), e);
        }
    }

    public record ColumnMetaDto(
            String fieldName,
            String title,
            int width,
            int order,
            boolean defaultSelected,
            String maskType,
            String align
    ) {}
}
