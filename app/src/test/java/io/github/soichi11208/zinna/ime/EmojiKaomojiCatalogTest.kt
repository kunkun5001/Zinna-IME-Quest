package io.github.soichi11208.zinna.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiKaomojiCatalogTest {

    @Test
    fun emojiCategoriesCoverTheMainGroups() {
        assertEquals(
            listOf("顔", "人", "動物・自然", "食べ物", "活動", "旅行・場所", "もの", "記号"),
            EmojiCatalog.categories.map { it.label },
        )
    }

    @Test
    fun everyCategoryHasItemsAndNoBlanks() {
        for (category in EmojiCatalog.categories + KaomojiCatalog.categories) {
            assertTrue(category.label, category.items.isNotEmpty())
            assertTrue(category.label, category.items.none { it.isBlank() })
        }
    }

    /** An emoji filed twice would show up in two tabs and split its 最近 entry. */
    @Test
    fun noEmojiIsFiledUnderTwoCategories() {
        val all = EmojiCatalog.categories.flatMap { it.items }
        assertEquals(all.size, all.distinct().size)
    }

    @Test
    fun kaomojiCategoriesEachOfferSeveral() {
        assertEquals(
            listOf(
                "喜び・笑い", "悲しみ・泣き", "怒り", "挨拶・お礼",
                "驚き・困惑", "愛情・照れ", "眠い・疲れ", "応援・その他",
            ),
            KaomojiCatalog.categories.map { it.label },
        )
        for (category in KaomojiCatalog.categories) {
            assertTrue(category.label, category.items.size >= 5)
            assertEquals(
                category.label,
                category.items.size,
                category.items.distinct().size,
            )
        }
    }
}
