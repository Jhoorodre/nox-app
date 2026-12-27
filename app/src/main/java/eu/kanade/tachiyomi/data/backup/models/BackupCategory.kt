package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import tachiyomi.domain.category.model.Category

@Serializable
class BackupCategory(
    @ProtoNumber(1) var name: String,
    @ProtoNumber(2) var order: Long = 0,
    @ProtoNumber(3) var id: Long = 0,
    // @ProtoNumber(3) val updateInterval: Int = 0, 1.x value not used in 0.x
    @ProtoNumber(100) var flags: Long = 0,
) {
    fun deepCopy(): BackupCategory = BackupCategory(
        name = name,
        order = order,
        id = id,
        flags = flags,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as BackupCategory
        return name == other.name &&
            order == other.order &&
            id == other.id &&
            flags == other.flags
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + order.hashCode()
        result = 31 * result + id.hashCode()
        result = 31 * result + flags.hashCode()
        return result
    }

    fun toCategory(id: Long) = Category(
        id = id,
        name = this@BackupCategory.name,
        flags = this@BackupCategory.flags,
        order = this@BackupCategory.order,
    )
}

val backupCategoryMapper = { category: Category ->
    BackupCategory(
        id = category.id,
        name = category.name,
        order = category.order,
        flags = category.flags,
    )
}
