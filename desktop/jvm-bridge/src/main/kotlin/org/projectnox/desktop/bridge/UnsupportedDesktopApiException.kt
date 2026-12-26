package org.projectnox.desktop.bridge

class UnsupportedDesktopApiException(val code: String, detail: String = "") :
    UnsupportedOperationException("Unsupported desktop API: $code${if (detail.isNotBlank()) " ($detail)" else ""}")
