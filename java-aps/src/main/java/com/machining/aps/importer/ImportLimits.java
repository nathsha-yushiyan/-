package com.machining.aps.importer;

/** 导入解析各阶段共用的安全/规模上限，防止恶意或误操作的超大文件拖垮内存与数据库。 */
final class ImportLimits {

    /** 列上限：异常宽表（成千上万列）通常是损坏文件。 */
    static final int MAX_COLUMNS = 512;
    static final int MAX_SHEETS = 50;
    static final int MAX_ZIP_ENTRIES = 2_000;
    static final long MAX_ZIP_ENTRY_BYTES = 64L * 1024 * 1024;

    private ImportLimits() {
    }
}
