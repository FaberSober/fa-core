package com.faber.core.vo.utils;

import java.io.Serializable;

/** 下拉选项的值保留实体主键类型。 */
public record SelectOption(Serializable value, String label) {
}
