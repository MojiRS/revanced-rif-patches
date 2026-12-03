package app.revanced.patches.rif.download

import app.revanced.patcher.extensions.InstructionExtensions.addInstructions
import app.revanced.patcher.extensions.InstructionExtensions.instructions
import app.revanced.patcher.fingerprint
import app.revanced.patcher.patch.PatchException
import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patches.rif.ads.platinumAdSlotFixPatch
import app.revanced.patches.rif.shared.RIF_COMPATIBILITY
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION = "Lapp/revanced/extension/rif/VideoDownloadDate;"
private const val DOWNLOAD_SERVICE = "Lcom/andrewshu/android/reddit/browser/download/DownloadService;"

// DownloadService.V(InputStream, Uri, File, Uri, boolean, boolean)V (same name in free and
// Platinum): the byte copy every download but v.redd.it goes through (w -> x/y/z -> V). It writes
// the stream into the File (before Android 10) or the MediaStore Uri (Android 10+), then adds the
// file to the gallery: m(File, String) before 10, U(Uri), which sets is_pending=0 and so triggers
// the scan, from 10. Matched by class and signature (V is the only method that takes these).
internal val downloadCopyFingerprint = fingerprint {
    returns("V")
    parameters(
        "Ljava/io/InputStream;", "Landroid/net/Uri;", "Ljava/io/File;", "Landroid/net/Uri;", "Z", "Z",
    )
    custom { _, classDef -> classDef.type == DOWNLOAD_SERVICE }
}

@Suppress("unused")
val videoDownloadDatePatch = bytecodePatch(
    name = "Video download date",
    description = "Saved videos get the download time as their date in gallery apps.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    extendWith("extensions/extension.rve")
    dependsOn(platinumAdSlotFixPatch)

    execute {
        val method = downloadCopyFingerprint.method

        // The two calls inside V that add the finished file to the gallery, found by their shape
        // (a call on DownloadService itself with `(Uri)V` / `(File, String)V`), not by name.
        fun indexOfSelfCall(vararg params: String): Int {
            val matches = method.instructions.withIndex().filter { (_, ins) ->
                val ref = (ins as? ReferenceInstruction)?.reference as? MethodReference
                ins.opcode == Opcode.INVOKE_DIRECT && ref != null &&
                    ref.definingClass == DOWNLOAD_SERVICE && ref.returnType == "V" &&
                    ref.parameterTypes.map { it.toString() } == params.toList()
            }
            if (matches.size != 1) {
                throw PatchException("DownloadService.V: expected one call with $params, found ${matches.size}")
            }
            return matches[0].index
        }

        val markReady = indexOfSelfCall("Landroid/net/Uri;") // U: is_pending = 0 (Android 10+)
        val addToGallery = indexOfSelfCall("Ljava/io/File;", "Ljava/lang/String;") // m (before 10)

        // The registers come from the calls themselves: {this, uri} and {this, file, mime}.
        fun regs(index: Int): FiveRegisterInstruction =
            method.instructions.elementAt(index) as FiveRegisterInstruction

        val uriCall = regs(markReady)
        val fileCall = regs(addToGallery)

        // Insert the later one first so the earlier index stays valid.
        val (late, early) = if (markReady > addToGallery) markReady to addToGallery else addToGallery to markReady
        fun stampUri() = """
            invoke-static { v${uriCall.registerC}, v${uriCall.registerD} }, $EXTENSION->stampUri(Landroid/content/Context;Landroid/net/Uri;)V
        """
        fun stampFile() = """
            invoke-static { v${fileCall.registerD} }, $EXTENSION->stampFile(Ljava/io/File;)V
        """
        method.addInstructions(late, if (late == markReady) stampUri() else stampFile())
        method.addInstructions(early, if (early == markReady) stampUri() else stampFile())
    }
}
