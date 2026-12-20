package com.dts.androidbox.service

import android.content.Context
import com.dts.androidbox.model.AndroidBox
import com.dts.androidbox.model.BoxInstallation
import com.dts.androidbox.model.InstallationHistoryEntry
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Xuất báo cáo Excel (.xlsx) đa sheet thuần Kotlin (không phụ thuộc Apache POI nặng):
 * BaoCao ADB | BaoCao LapDat | NhatKy ThayDoi | ThongKe
 */
object XLSXExporter {

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("vi", "VN"))

    fun export(
        context: Context,
        boxes: List<AndroidBox>,
        installations: List<BoxInstallation>,
        history: List<InstallationHistoryEntry>
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "DTS_BaoCao_$stamp.xlsx")

        val sheet1Rows = mutableListOf(
            listOf("STT", "Tên hiển thị", "IP:Port", "MAC", "Email AirDroid", "Trạng thái", "Địa chỉ GPS", "Ghi chú")
        )
        boxes.forEachIndexed { i, b ->
            sheet1Rows += listOf(
                "${i + 1}",
                b.displayTitle,
                b.address,
                b.macAddress.orEmpty(),
                b.airDroidEmail.orEmpty(),
                if (b.isCompleted) "Hoàn thành" else "Chưa hoàn thành",
                b.locationName.orEmpty(),
                b.note.orEmpty()
            )
        }

        val sheet2Rows = mutableListOf(
            listOf("STT", "Tác vụ", "MAC", "MAC cũ", "Dịch vụ", "ID STV", "ID dịch vụ", "Hạn sử dụng", "Địa chỉ", "Phòng", "Email AirDroid", "Ghi chú", "Thời gian", "Lat", "Lon")
        )
        installations.forEachIndexed { i, it ->
            sheet2Rows += listOf(
                "${i + 1}",
                it.actionType.label,
                it.macAddress,
                it.oldMacAddress.orEmpty(),
                it.service.label,
                it.internationalId.orEmpty(),
                it.serviceId.orEmpty(),
                it.expiryDisplayText().orEmpty(),
                it.address,
                it.room.orEmpty(),
                it.email.orEmpty(),
                it.note.orEmpty(),
                dateFmt.format(Date(it.installedAt)),
                it.latitude?.toString().orEmpty(),
                it.longitude?.toString().orEmpty()
            )
        }

        val sheet3Rows = mutableListOf(
            listOf("STT", "Thời gian", "Tác vụ", "MAC", "Dịch vụ", "Địa chỉ", "Tóm tắt thay đổi", "Người thao tác")
        )
        history.forEachIndexed { i, h ->
            sheet3Rows += listOf(
                "${i + 1}",
                dateFmt.format(Date(h.timestamp)),
                h.actionType.label,
                h.macAddress,
                h.service.label,
                h.address,
                h.summary,
                h.updatedBy.orEmpty()
            )
        }

        val byService = installations.groupBy { it.service.label }
        val sheet4Rows = mutableListOf(
            listOf("Chỉ số", "Số lượng"),
            listOf("Tổng số Box ADB đã lưu", "${boxes.size}"),
            listOf("Tổng số bản lắp đặt", "${installations.size}"),
            listOf("Tổng số bản ghi nhật ký", "${history.size}")
        )
        byService.forEach { (svc, items) ->
            sheet4Rows += listOf("Dịch vụ: $svc", "${items.size}")
        }

        val sheets = listOf(
            "BaoCao ADB" to sheet1Rows,
            "BaoCao LapDat" to sheet2Rows,
            "NhatKy ThayDoi" to sheet3Rows,
            "ThongKe" to sheet4Rows
        )

        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putEntry(zos, "[Content_Types].xml", contentTypesXml(sheets.size))
            putEntry(zos, "_rels/.rels", rootRelsXml())
            putEntry(zos, "xl/workbook.xml", workbookXml(sheets.map { it.first }))
            putEntry(zos, "xl/_rels/workbook.xml.rels", workbookRelsXml(sheets.size))
            putEntry(zos, "xl/styles.xml", stylesXml())
            sheets.forEachIndexed { idx, (_, rows) ->
                putEntry(zos, "xl/worksheets/sheet${idx + 1}.xml", sheetXml(rows))
            }
        }
        return outFile
    }

    private fun putEntry(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.reverse().toString()
    }

    private fun sheetXml(rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { rIdx, row ->
            val rNum = rIdx + 1
            sb.append("""<row r="$rNum">""")
            row.forEachIndexed { cIdx, cell ->
                val ref = "${colName(cIdx)}$rNum"
                val styleAttr = if (rIdx == 0) " s=\"1\"" else ""
                sb.append("""<c r="$ref" t="inlineStr"$styleAttr><is><t>${esc(cell)}</t></is></c>""")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun contentTypesXml(sheetCount: Int): String {
        val overrides = (1..sheetCount).joinToString("") {
            """<Override PartName="/xl/worksheets/sheet$it.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
  $overrides
</Types>"""
    }

    private fun rootRelsXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun workbookXml(names: List<String>): String {
        val sheets = names.mapIndexed { idx, name ->
            """<sheet name="${esc(name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>"""
        }.joinToString("")
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>$sheets</sheets>
</workbook>"""
    }

    private fun workbookRelsXml(sheetCount: Int): String {
        val rels = (1..sheetCount).joinToString("") {
            """<Relationship Id="rId$it" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$it.xml"/>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  $rels
  <Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""
    }

    private fun stylesXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts>
  <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF1D4ED8"/></patternFill></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/></cellXfs>
</styleSheet>"""
}
