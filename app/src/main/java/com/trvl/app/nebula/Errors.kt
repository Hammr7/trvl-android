package com.trvl.app.nebula

/** Why a sync failed. The UI maps each one to a localised message; [NebulaException.message] is for logs. */
enum class NebulaError {
    /** No mirror or key server answered, or HTTP failed. */
    NETWORK,

    /** A response was bigger than its cap. */
    TOO_LARGE,

    /** The signed document is not for the configured fingerprint. */
    NOT_THIS_CATALOG,

    /** The Ed25519 signature does not verify. */
    BAD_SIGNATURE,

    /** The day code is not in the manifest (expired or revoked), and no fresh one could be fetched. */
    CODE_REVOKED,

    /** A box, archive or row is damaged, or a mirror served a file whose hash does not match. */
    CORRUPT,

    /** The boot configuration is incomplete or not https. */
    BAD_CONFIG,

    /** Reading or writing the local database failed. */
    STORAGE,
}

class NebulaException(val error: NebulaError, message: String, cause: Throwable? = null) : Exception(message, cause)
