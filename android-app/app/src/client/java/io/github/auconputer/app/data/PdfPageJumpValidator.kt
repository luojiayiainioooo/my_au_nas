package io.github.auconputer.app.data

/**
 * PDF 页码输入校验结果（C1）。
 */
sealed class PdfJumpParseResult {
    data class Valid(val zeroBasedPage: Int, val oneBasedPage: Int) : PdfJumpParseResult()
    data class Invalid(val message: String) : PdfJumpParseResult()
}

/**
 * 校验 PDF 精确跳页输入，仅接受 `1..pageCount` 范围内的十进制正整数。
 */
fun validatePdfPageJumpInput(rawInput: String, pageCount: Int): PdfJumpParseResult {
    if (pageCount <= 0) {
        return PdfJumpParseResult.Invalid("文档页数未知或暂不可用，无法跳页")
    }
    if (pageCount == 1) {
        return PdfJumpParseResult.Invalid("当前文档仅 1 页，无需跳页")
    }

    val trimmed = rawInput.trim()
    val rangeMessage = "请输入 1–$pageCount 之间的整数"
    if (trimmed.isEmpty()) {
        return PdfJumpParseResult.Invalid(rangeMessage)
    }

    // 仅允许 ASCII 十进制数字，禁止正负号、小数点、中间空格及非数字字符，并防整数溢出。
    var oneBased = 0L
    val maxPage = pageCount.toLong()
    for (ch in trimmed) {
        if (ch !in '0'..'9') {
            return PdfJumpParseResult.Invalid(rangeMessage)
        }
        oneBased = oneBased * 10L + (ch - '0')
        if (oneBased > maxPage) {
            return PdfJumpParseResult.Invalid(rangeMessage)
        }
    }

    if (oneBased < 1L) {
        return PdfJumpParseResult.Invalid(rangeMessage)
    }

    val validPage = oneBased.toInt()
    return PdfJumpParseResult.Valid(
        zeroBasedPage = validPage - 1,
        oneBasedPage = validPage
    )
}
