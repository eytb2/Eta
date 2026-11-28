package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable

/**
 * 会话内「查找」状态（浏览器 Ctrl+F 式）。
 *
 * [locations] 按消息顺序展开当前已加载消息的全部命中；[activeIndex] 指向上下跳转的当前目标。
 * 命中只统计已加载到内存的消息：更早的分页由用户上翻触发加载后自动并入。
 */
@Immutable
internal data class FindInConversationState(
    val query: String = "",
    val locations: List<SearchMatchLocation> = emptyList(),
    val activeIndex: Int = -1,
    /** 输入防抖中或正在计算命中，UI 据此避免闪现「无结果」。 */
    val isSearching: Boolean = false,
    /** 查找浮条是否展开；关闭后保留 query 以便再次打开时续用。 */
    val visible: Boolean = false,
) {
    val activeLocation: SearchMatchLocation? get() = locations.getOrNull(activeIndex)

    val totalMatches: Int get() = locations.size

    /** 是否还有未加载的更早消息可能包含命中；由调用方结合 hasEarlierMessages 判断。 */
    val hasResults: Boolean get() = locations.isNotEmpty()

    companion object {
        val Idle = FindInConversationState()
    }
}
