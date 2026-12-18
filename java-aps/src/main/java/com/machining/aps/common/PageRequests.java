package com.machining.aps.common;

/**
 * 分页参数归一化（架构优化 #4）。
 *
 * <p>全系统统一约定：page 从 1 开始；缺省每页 20 条；每页最大 200 条，
 * 防止前端一次拉全表把内存/网络压垮。需要导出全量数据时走专门的
 * 导出接口，而不是把 size 调大。
 */
public final class PageRequests {
    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 200;

    private PageRequests() {
    }

    public static int normalizePage(Integer page) {
        return page == null || page < 1 ? DEFAULT_PAGE : page;
    }

    public static int normalizeSize(Integer size) {
        return size == null || size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    public static int offset(int page, int size) {
        return (page - 1) * size;
    }
}
