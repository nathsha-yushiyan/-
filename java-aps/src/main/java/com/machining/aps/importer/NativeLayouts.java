package com.machining.aps.importer;

import com.machining.aps.importer.WorkbookSheetReader.SheetData;
import java.util.List;

/**
 * 厂家原生表格布局的注册与分发：按表头指纹在通用装配之前识别原生布局
 * （设备清单、主要设备清单、人员技能等级表、在制总表、工时定额卡片）。
 * 指纹必须足够特异，不能命中系统提供的标准导入模板。
 */
final class NativeLayouts {

    private static final List<NativeLayout> LAYOUTS = List.of(
            new NativeEquipmentLayout(),
            new NativePersonnelLayout(),
            new NativeWipLayout(),
            new NativeQuotaLayout());

    private NativeLayouts() {
    }

    static ParsedImport.File tryExtract(ImportType type, String fileKind,
                                        List<SheetData> sheets, NativeImportOptions options) {
        if (!options.enabled()) {
            return null;
        }
        for (NativeLayout layout : LAYOUTS) {
            if (layout.matches(type, sheets)) {
                return layout.extract(type, fileKind, sheets, options);
            }
        }
        return null;
    }
}
