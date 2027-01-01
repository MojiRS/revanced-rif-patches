package app.revanced.patches.rif.shared

import app.revanced.patcher.extensions.InstructionExtensions.addInstructions
import app.revanced.patcher.extensions.InstructionExtensions.instructions
import app.revanced.patcher.fingerprint
import app.revanced.patcher.patch.PatchException
import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patches.rif.ads.platinumAdSlotFixPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

private const val EXTENSION = "Lapp/revanced/extension/rif/VideoLinks;"
private const val VIDEO_MODEL = "Lcom/andrewshu/android/reddit/things/objects/ThreadMediaRedditVideo;"

// rif's Reddit video player-link metadata request builder (free j2.a$b.e0 /
// Platinum k2.a$b.e0): static (Uri playerLink) -> Uri, turning
// reddit.com/link/{id}/video/{mediaId}/player into /api/info.json?id=t3_{id}.
// Used only to locate the loader class; matched by shape + its strings (both builds).
private val videoInfoRequestFingerprint = fingerprint {
    custom { method, _ ->
        AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.returnType == "Landroid/net/Uri;" &&
            method.parameterTypes.size == 1 &&
            method.parameterTypes[0].toString() == "Landroid/net/Uri;" &&
            method.implementation?.instructions?.let { insns ->
                val strings = insns.filter { it.opcode == Opcode.CONST_STRING }
                    .map { (it as ReferenceInstruction).reference.toString() }
                "info.json" in strings && "video" in strings
            } == true
    }
}

/**
 * Lets rif's own player open videos posted in comments. Shared by "Fix comment video links" (taps on
 * the link) and "Inline comment images" (full screen from an inline video hands rif the same link).
 */
val commentVideoStreamsPatch = bytecodePatch(
    description = "Makes rif's video player find the streams of videos posted in comments.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(platinumAdSlotFixPatch)
    extendWith("extensions/extension.rve")

    execute {
        // The loader's result handler: (ThreadMediaRedditVideo) -> void, in the same class as
        // the request builder. It shows "error retrieving…" when the result is null; before
        // that, substitute a video built from the link's streams. p0 = loader, p1 = result.
        val loaderClass = videoInfoRequestFingerprint.classDef
        val onResult = proxy(loaderClass).mutableClass.methods.firstOrNull {
            it.returnType == "V" && it.parameterTypes.size == 1 &&
                it.parameterTypes[0].toString() == VIDEO_MODEL
        } ?: throw PatchException("video loader result handler not found in ${loaderClass.type}")
        onResult.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION->orStreamFallback(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object p1
                check-cast p1, $VIDEO_MODEL
            """,
        )
    }
}
