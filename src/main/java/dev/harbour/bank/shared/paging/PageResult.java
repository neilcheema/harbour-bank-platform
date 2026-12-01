package dev.harbour.bank.shared.paging;

import java.util.List;
import java.util.function.Function;

/** One page of a larger list, plus enough information for a client to build "next page" links. */
public record PageResult<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

    public PageResult {
        items = List.copyOf(items);
    }

    public static <T> PageResult<T> of(List<T> items, int page, int size, long totalItems) {
        int totalPages = (int) ((totalItems + size - 1) / size);
        return new PageResult<>(items, page, size, totalItems, totalPages);
    }

    public <R> PageResult<R> map(Function<? super T, ? extends R> mapper) {
        return new PageResult<>(items.stream().<R>map(mapper).toList(), page, size, totalItems, totalPages);
    }
}
