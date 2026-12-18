package com.machining.aps.importer;

import com.fasterxml.jackson.databind.JsonNode;
import com.machining.aps.common.ApiException;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 导入文件解析入口（门面）：
 * <ol>
 *   <li>{@link ImportFileDetector}：按魔数识别 XLS/XLSX/XLSM/CSV，含防压缩炸弹校验；</li>
 *   <li>{@link WorkbookSheetReader}：POI / 手写 CSV 读取，规整为非空行 + 合并单元格展开；</li>
 *   <li>{@link ImportRowAssembler}：表头识别、列绑定、横表展开、逐行类型转换与校验；</li>
 *   <li>{@link MappingConfig}/{@link HeaderMatcher}：用户自定义列映射与模糊表头打分。</li>
 * </ol>
 * 本类只保留对外 API（parse / validateMapping）与文件大小上限常量，供上传配置与服务层引用。
 */
@Component
public class SpreadsheetParser {

    /** 上传文件大小上限（multipart 配置也引用此常量）。 */
    public static final int MAX_FILE_BYTES = 10 * 1024 * 1024;
    /** 展开合并/横表后允许的数据行上限。 */
    public static final int MAX_DATA_ROWS = 20_000;

    public void validateMapping(ImportType type, JsonNode mappingNode) {
        MappingConfig.parse(mappingNode, type);
    }

    public ParsedImport.File parse(ImportType type, byte[] bytes, String filename, JsonNode mappingNode) {
        if (bytes == null || bytes.length == 0) {
            throw ImportErrors.badRequest("上传文件为空");
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw ImportErrors.badRequest("文件不能超过 10MB");
        }
        MappingConfig mapping = MappingConfig.parse(mappingNode, type);
        NativeImportOptions nativeOptions = NativeImportOptions.parse(mappingNode);
        ImportFileDetector.DetectedFile detected = ImportFileDetector.detect(bytes, filename);
        try {
            List<SheetData> sheets = WorkbookSheetReader.read(bytes, detected.kind());
            ParsedImport.File nativeFile =
                    NativeLayouts.tryExtract(type, detected.kind(), sheets, nativeOptions);
            if (nativeFile != null) {
                return nativeFile;
            }
            return ImportRowAssembler.assemble(type, detected.kind(), sheets, mapping);
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw ImportErrors.badRequest("无法解析文件：" + safeParseMessage(exception));
        }
    }

    private static String safeParseMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        return ParsedImport.Row.truncate(message.replaceAll("[\\r\\n]", " "), 300);
    }
}
