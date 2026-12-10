package dev.zremote.ptp

/** Codes d'opération PTP standard (ISO 15740 tableau 22). */
object Op {
    const val GET_DEVICE_INFO = 0x1001
    const val OPEN_SESSION = 0x1002
    const val CLOSE_SESSION = 0x1003
    const val GET_STORAGE_IDS = 0x1004
    const val GET_STORAGE_INFO = 0x1005
    const val GET_NUM_OBJECTS = 0x1006
    const val GET_OBJECT_HANDLES = 0x1007
    const val GET_OBJECT_INFO = 0x1008
    const val GET_OBJECT = 0x1009
    const val GET_THUMB = 0x100A
    const val DELETE_OBJECT = 0x100B
    const val INITIATE_CAPTURE = 0x100E
    const val POWER_DOWN = 0x1013
    const val GET_DEVICE_PROP_DESC = 0x1014
    const val GET_DEVICE_PROP_VALUE = 0x1015
    const val SET_DEVICE_PROP_VALUE = 0x1016
    const val TERMINATE_OPEN_CAPTURE = 0x1018
    const val GET_PARTIAL_OBJECT = 0x101B
    const val INITIATE_OPEN_CAPTURE = 0x101C
}

/** Formats d'objet (ISO 15740 tableau 18). Les NEF Nikon sont déclarés « Undefined » (0x3000). */
object ObjectFormat {
    const val UNDEFINED = 0x3000
    const val ASSOCIATION = 0x3001
    const val MOV = 0x300D
    const val JPEG = 0x3801
    const val TIFF = 0x380D
    const val MP4 = 0xB982

    fun isFolder(f: Int) = f == ASSOCIATION
    fun isVideo(f: Int) = f == MOV || f == MP4
    fun extension(f: Int, filename: String): String =
        filename.substringAfterLast('.', "").lowercase().ifEmpty { if (f == JPEG) "jpg" else if (f == TIFF) "tif" else "bin" }
}

/** Codes de réponse PTP standard (ISO 15740 tableau 27). */
object Resp {
    const val OK = 0x2001
    const val GENERAL_ERROR = 0x2002
    const val SESSION_NOT_OPEN = 0x2003
    const val INVALID_TRANSACTION_ID = 0x2004
    const val OPERATION_NOT_SUPPORTED = 0x2005
    const val PARAMETER_NOT_SUPPORTED = 0x2006
    const val INCOMPLETE_TRANSFER = 0x2007
    const val INVALID_OBJECT_HANDLE = 0x2009
    const val DEVICE_PROP_NOT_SUPPORTED = 0x200A
    const val STORE_FULL = 0x200C
    const val OBJECT_WRITE_PROTECTED = 0x200D
    const val STORE_READ_ONLY = 0x200E
    const val ACCESS_DENIED = 0x200F
    const val DEVICE_BUSY = 0x2019
    const val INVALID_DEVICE_PROP_FORMAT = 0x201B
    const val INVALID_DEVICE_PROP_VALUE = 0x201C
    const val INVALID_PARAMETER = 0x201D
    const val SESSION_ALREADY_OPEN = 0x201E
    const val TRANSACTION_CANCELLED = 0x201F
}

/** Codes d'événement PTP standard (ISO 15740 tableau 28). */
object Evt {
    const val CANCEL_TRANSACTION = 0x4001
    const val OBJECT_ADDED = 0x4002
    const val OBJECT_REMOVED = 0x4003
    const val STORE_ADDED = 0x4004
    const val STORE_REMOVED = 0x4005
    const val DEVICE_PROP_CHANGED = 0x4006
    const val OBJECT_INFO_CHANGED = 0x4007
    const val DEVICE_INFO_CHANGED = 0x4008
    const val STORE_FULL = 0x400A
    const val STORAGE_INFO_CHANGED = 0x400C
    const val CAPTURE_COMPLETE = 0x400D
}

/** Codes de propriété PTP standard (ISO 15740 tableau 30). */
object Prop {
    const val BATTERY_LEVEL = 0x5001
    const val IMAGE_SIZE = 0x5003
    const val COMPRESSION_SETTING = 0x5004
    const val WHITE_BALANCE = 0x5005
    const val F_NUMBER = 0x5007
    const val FOCAL_LENGTH = 0x5008
    const val FOCUS_MODE = 0x500A
    const val EXPOSURE_METERING_MODE = 0x500B
    const val FLASH_MODE = 0x500C
    const val EXPOSURE_TIME = 0x500D
    const val EXPOSURE_PROGRAM_MODE = 0x500E
    const val EXPOSURE_INDEX = 0x500F
    const val EXPOSURE_BIAS_COMPENSATION = 0x5010
    const val DATE_TIME = 0x5011
    const val STILL_CAPTURE_MODE = 0x5013
    const val FOCUS_METERING_MODE = 0x501C
}

/**
 * Codes propres à Nikon, repris de libgphoto2 (camlibs/ptp2/ptp.h).
 * Leur disponibilité sur le Z6 III doit être confirmée par l'inventaire de la phase 0
 * (DeviceInfo.operationsSupported) : rien ici n'est garanti pour ce boîtier.
 */
object NikonOp {
    const val INITIATE_CAPTURE_REC_IN_SDRAM = 0x90C0
    const val AF_DRIVE = 0x90C1
    const val CHANGE_CAMERA_MODE = 0x90C2
    const val GET_LARGE_THUMB = 0x90C4
    const val GET_EVENT = 0x90C7
    const val DEVICE_READY = 0x90C8
    const val GET_VENDOR_PROP_CODES = 0x90CA
    const val AF_AND_CAPTURE_REC_IN_SDRAM = 0x90CB
    const val GET_PREVIEW_IMG = 0x9200
    const val START_LIVE_VIEW = 0x9201
    const val END_LIVE_VIEW = 0x9202
    const val GET_LIVE_VIEW_IMG = 0x9203
    const val MF_DRIVE = 0x9204
    const val CHANGE_AF_AREA = 0x9205
    const val AF_DRIVE_CANCEL = 0x9206
    const val INITIATE_CAPTURE_REC_IN_MEDIA = 0x9207
    const val GET_VENDOR_STORAGE_IDS = 0x9209
    const val START_MOVIE_REC_IN_CARD = 0x920A
    const val END_MOVIE_REC = 0x920B
    const val TERMINATE_CAPTURE = 0x920C
    /** Liste des codes propres au boîtier (Z récents, à la place de GetVendorPropCodes) : paramètre 0 = réglages. */
    const val GET_VENDOR_CODES = 0x9439
    /** Appairage Wi-Fi (Z récents) : code à 4 chiffres affiché par le boîtier (u32 nombre + un octet par chiffre). */
    const val GET_PAIRING_CODE = 0x952B
    /** Appairage Wi-Fi : résultat de la comparaison des codes (0x2001 correspond, 0x2002 refus). */
    const val SET_PAIRING_RESULT = 0x935A
}

/**
 * Propriétés propres à Nikon (libgphoto2). SHUTTER_SPEED : valeur u32 = numérateur << 16 | dénominateur,
 * 0xFFFFFFFF = pose B. À confirmer sur Z6 III (inventaire de la phase 0).
 */
object NikonProp {
    const val SHUTTER_SPEED = 0xD100
    /** Asservissement AF des photos (Z : StillFocusMode, u8). Hypothèse H23. */
    const val STILL_FOCUS_MODE = 0xD061
    /** Mode de zone AF des photos (Z : StillFocusMeteringMode, u8). Hypothèse H23. */
    const val AF_AREA_MODE = 0xD05D
    /** Détection du sujet (code 32 bits, annoncé par GetVendorCodes 0x9439). Hypothèse H23. */
    const val AF_SUBJECT_DETECTION = 0x1D005
    // Réglages proposés en tuiles (codes libgphoto2 ; valeurs : hypothèse H24, voir CameraSettings)
    const val CAPTURE_AREA_CROP = 0xD030
    const val AF_LOCK_ON_ACROSS = 0xD046
    const val AF_LOCK_ON_MOVE = 0xD047
    const val AFC_PRIORITY = 0xD048
    const val AFS_PRIORITY = 0xD049
    const val AF_ACTIVATION = 0xD04B
    const val AF_LOCK_ON = 0xD051
    const val ISO_AUTO = 0xD054
    // Sous-réglages (troisième niveau du menu rapide ; codes libgphoto2, valeurs : hypothèse H25)
    /** Plafond de l'ISO auto (index d'une table, u8). */
    const val ISO_AUTO_HI_LIMIT = 0xD183
    /** Vitesse minimale de l'ISO auto (index d'une table, u8 ; table « z6 » de libgphoto2). */
    const val ISO_AUTO_SHUTTER_TIME = 0xD164
    /** Température de couleur de la balance des blancs « K » (kelvins). */
    const val WB_COLOR_TEMPERATURE = 0xD01E
    /** Correction de l'éclair (i8, en sixièmes d'IL). */
    const val FLASH_EXPOSURE_COMPENSATION = 0xD126
    const val VIBRATION_REDUCTION = 0xD138
    const val ACTIVE_D_LIGHTING = 0xD14E
    const val AF_ASSIST = 0xD163
    const val LOW_LIGHT_AF = 0xD17A
    const val MOVIE_AF_SPEED = 0xD17C
    const val MOVIE_AF_TRACKING = 0xD17E
    const val LV_ZOOM_RATIO = 0xD1A3
    /** Indicateur d'exposition du posemètre (lecture seule). */
    const val EXPOSURE_INDICATE = 0xD1B1
    const val ACTIVE_PIC_CTRL = 0xD200
    const val SILENT_PHOTOGRAPHY = 0xD315
}

/** Codes de réponse propres à Nikon (libgphoto2). */
object NikonResp {
    const val HARDWARE_ERROR = 0xA001
    const val OUT_OF_FOCUS = 0xA002
    const val CHANGE_CAMERA_MODE_FAILED = 0xA003
    const val INVALID_STATUS = 0xA004
    const val SET_PROPERTY_NOT_SUPPORTED = 0xA005
    const val SHUTTER_SPEED_BULB = 0xA008
    const val NOT_LIVE_VIEW = 0xA00B
    const val MF_DRIVE_STEP_END = 0xA00C
    const val MF_DRIVE_STEP_INSUFFICIENCY = 0xA00E
    /** Déclenchement en cours (pose B, obturateur silencieux / électronique, image de vidéo) : l'appareil est occupé. */
    const val BULB_RELEASE_BUSY = 0xA200
    const val SILENT_RELEASE_BUSY = 0xA201
    const val MOVIE_FRAME_RELEASE_BUSY = 0xA202

    /** Réponse qui signifie « occupé, réessayez » (DeviceBusy standard ou déclenchement Nikon en cours). */
    fun isBusy(code: Int) = code == Resp.DEVICE_BUSY || code in BULB_RELEASE_BUSY..MOVIE_FRAME_RELEASE_BUSY
}

/** Codes d'événement propres à Nikon (libgphoto2). */
object NikonEvt {
    const val OBJECT_ADDED_IN_SDRAM = 0xC101
    const val CAPTURE_COMPLETE_REC_IN_SDRAM = 0xC102
}

/** Libellés lisibles pour les journaux et le banc de test. */
object PtpNames {
    private fun table(vararg objs: Any): Map<Int, String> = objs.flatMap { o ->
        o.javaClass.declaredFields.filter { it.type == Int::class.javaPrimitiveType && java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { f -> f.isAccessible = true; f.getInt(null) to f.name }
    }.toMap()

    private val ops by lazy { table(Op, NikonOp) }
    private val resps by lazy { table(Resp, NikonResp) }
    private val evts by lazy { table(Evt, NikonEvt) }
    private val props by lazy { table(Prop, NikonProp) }

    fun op(code: Int) = label(ops, code)
    fun resp(code: Int) = label(resps, code)
    fun evt(code: Int) = label(evts, code)
    fun prop(code: Int) = label(props, code)

    private fun label(t: Map<Int, String>, code: Int) = t[code]?.let { "$it(0x%04X)".format(code) } ?: "0x%04X".format(code)
}

/** Opérations propres aux ponts vers d'autres protocoles (appareils Sony) : hors des plages PTP et Nikon utilisées. */
object BridgeOp {
    /** Zoom optique d'un cran ; paramètre 1 : téléobjectif, 0 : grand-angle. */
    const val ZOOM = 0x9F01
}
