package anissia.board.repository.jooq

import anissia.support.jooqColumn
import anissia.support.jooqTable
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Query
import org.jooq.Record1
import org.jooq.Select
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

object BoardTopicTable {
    const val NAME = "board_topic"

    val TABLE = jooqTable(NAME)
    val TOPIC_NO = jooqColumn(NAME, "topic_no", SQLDataType.BIGINT)
    val POST_COUNT = jooqColumn(NAME, "post_count", SQLDataType.INTEGER)
}

object BoardPostTable {
    const val NAME = "board_post"

    val TABLE = jooqTable(NAME)
    val TOPIC_NO = jooqColumn(NAME, "topic_no", SQLDataType.BIGINT)
}

@Repository
class BoardQueryRepository(
    private val dsl: DSLContext,
) {
    @Transactional
    fun updatePostCount(topicNos: Collection<Long>): Int =
        if (topicNos.isEmpty()) 0 else updatePostCountOf(dsl, topicNos).execute()

    @Transactional(readOnly = true)
    fun countPostCountMismatch(): Int = postCountMismatchOf(dsl).fetchOne(0, Int::class.java) ?: 0

    @Transactional
    fun updatePostCountAll(): Int = updatePostCountOfAll(dsl).execute()

    internal companion object {
        fun updatePostCountOf(dsl: DSLContext, topicNos: Collection<Long>): Query =
            dsl.update(BoardTopicTable.TABLE)
                .set(BoardTopicTable.POST_COUNT, postCountOfCurrentRow())
                .where(BoardTopicTable.TOPIC_NO.`in`(topicNos))

        fun updatePostCountOfAll(dsl: DSLContext): Query =
            dsl.update(BoardTopicTable.TABLE)
                .set(BoardTopicTable.POST_COUNT, postCountOfCurrentRow())

        fun postCountMismatchOf(dsl: DSLContext): Select<Record1<Int>> =
            dsl.selectCount()
                .from(BoardTopicTable.TABLE)
                .where(BoardTopicTable.POST_COUNT.ne(postCountOfCurrentRow()))

        private fun postCountOfCurrentRow(): Field<Int> =
            DSL.field(
                DSL.select(DSL.count())
                    .from(BoardPostTable.TABLE)
                    .where(BoardPostTable.TOPIC_NO.eq(BoardTopicTable.TOPIC_NO)),
            ).minus(1)
    }
}
