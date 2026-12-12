package com.faber.core.config.easyexcel.converter;

import com.alibaba.excel.converters.Converter;
import com.alibaba.excel.enums.CellDataTypeEnum;
import com.alibaba.excel.metadata.GlobalConfiguration;
import com.alibaba.excel.metadata.data.ReadCellData;
import com.alibaba.excel.metadata.data.WriteCellData;
import com.alibaba.excel.metadata.property.ExcelContentProperty;
import com.faber.core.exception.BuzzException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

/** Excel 年月文本与 LocalDate 互转，导入时取当月第一天。 */
public class YearMonthConverter implements Converter<LocalDate> {
    @Override
    public LocalDate convertToJavaData(ReadCellData<?> cell, ExcelContentProperty property, GlobalConfiguration config) {
        if (cell == null || cell.getType() == CellDataTypeEnum.EMPTY) return null;
        String value = cell.getStringValue();
        if (value != null && value.isBlank()) return null;
        try {
            return YearMonth.parse(value == null ? "" : value.trim()).atDay(1);
        } catch (DateTimeParseException e) {
            throw new BuzzException("年月请按 YYYY-MM 格式填写");
        }
    }

    @Override
    public WriteCellData<String> convertToExcelData(LocalDate value, ExcelContentProperty property, GlobalConfiguration config) {
        return new WriteCellData<>(value == null ? "" : YearMonth.from(value).toString());
    }
}
