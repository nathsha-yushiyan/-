package com.machining.aps.importer;

import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.util.List;

/**
 * 厂家原生 Excel 布局适配器：不依赖通用表头打分，而是按表的固定结构
 * （标题行、合并表头、定额卡横排等）直接抽取为标准导入行。
 */
interface NativeLayout {

    boolean matches(ImportType type, List<SheetData> sheets);

    ParsedImport.File extract(ImportType type, String fileKind,
                              List<SheetData> sheets, NativeImportOptions options);
}
