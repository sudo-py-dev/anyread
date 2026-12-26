package com.sudopydev.anyread

import com.sudopydev.anyread.Detect.Kind

internal object FileMime {
    fun fromKind(kind: Kind): String = when (kind) {
        Kind.PDF -> "application/pdf"
        Kind.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        Kind.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        Kind.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        Kind.JSON -> "application/json"
        Kind.XML -> "application/xml"
        Kind.CSV -> "text/csv"
        Kind.MARKDOWN -> "text/markdown"
        Kind.HTML -> "text/html"
        Kind.SVG -> "image/svg+xml"
        Kind.RTF -> "application/rtf"
        Kind.ODT -> "application/vnd.oasis.opendocument.text"
        Kind.ODS -> "application/vnd.oasis.opendocument.spreadsheet"
        Kind.ODP -> "application/vnd.oasis.opendocument.presentation"
        Kind.LEGACY_DOC -> "application/msword"
        Kind.LEGACY_XLS -> "application/vnd.ms-excel"
        Kind.LEGACY_PPT -> "application/vnd.ms-powerpoint"
        else -> "text/plain"
    }
}
