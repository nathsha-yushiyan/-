package com.machining.aps.common;

import java.util.List;

public record PageResponse<T>(
        List<T> items,
        long total,
        int page,
        int size,
        int pages
) {
    public static <T> PageResponse<T> of(List<T> items, long total, int page, int size) {
        int pages = size == 0 ? 0 : (int) ((total + size - 1) / size);
        return new PageResponse<>(items, total, page, size, pages);
    }
}
