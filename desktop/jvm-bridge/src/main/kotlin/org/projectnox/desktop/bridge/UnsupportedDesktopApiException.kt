package org.projectnox.desktop.bridge

class UnsupportedDesktopApiException(api: String, detail: String = "") :
    UnsupportedOperationException("Unsupported desktop API: $api${if (detail.isNotBlank()) " ($detail)" else ""}")
