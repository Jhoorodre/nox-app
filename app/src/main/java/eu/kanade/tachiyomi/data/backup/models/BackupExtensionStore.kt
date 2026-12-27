package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import mihon.domain.extension.model.ExtensionStore

@Serializable
class BackupExtensionStore(
    @ProtoNumber(1) var indexUrl: String = "",
    @ProtoNumber(2) var name: String = "",
    @ProtoNumber(3) var badgeLabel: String? = null,
    @ProtoNumber(5) var signingKey: String = "",
    @ProtoNumber(4) var contactWebsite: String = "",
    @ProtoNumber(6) var contactDiscord: String? = null,
    @ProtoNumber(7) var isLegacy: Boolean? = null,
    @ProtoNumber(8) var extensionListUrl: String? = null,
) {
    fun deepCopy(): BackupExtensionStore = BackupExtensionStore(
        indexUrl = indexUrl,
        name = name,
        badgeLabel = badgeLabel,
        signingKey = signingKey,
        contactWebsite = contactWebsite,
        contactDiscord = contactDiscord,
        isLegacy = isLegacy,
        extensionListUrl = extensionListUrl,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as BackupExtensionStore
        return indexUrl == other.indexUrl &&
            name == other.name &&
            badgeLabel == other.badgeLabel &&
            signingKey == other.signingKey &&
            contactWebsite == other.contactWebsite &&
            contactDiscord == other.contactDiscord &&
            isLegacy == other.isLegacy &&
            extensionListUrl == other.extensionListUrl
    }

    override fun hashCode(): Int {
        var result = indexUrl.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + (badgeLabel?.hashCode() ?: 0)
        result = 31 * result + signingKey.hashCode()
        result = 31 * result + contactWebsite.hashCode()
        result = 31 * result + (contactDiscord?.hashCode() ?: 0)
        result = 31 * result + (isLegacy?.hashCode() ?: 0)
        result = 31 * result + (extensionListUrl?.hashCode() ?: 0)
        return result
    }
}

val backupExtensionStoreMapper = { store: ExtensionStore ->
    BackupExtensionStore(
        indexUrl = store.indexUrl,
        name = store.name,
        badgeLabel = store.badgeLabel,
        signingKey = store.signingKey,
        contactWebsite = store.contact.website,
        contactDiscord = store.contact.discord,
        isLegacy = store.isLegacy,
        extensionListUrl = store.extensionListUrl,
    )
}
