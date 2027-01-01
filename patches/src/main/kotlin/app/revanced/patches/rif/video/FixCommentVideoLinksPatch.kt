package app.revanced.patches.rif.video

import app.revanced.patcher.patch.bytecodePatch
import app.revanced.patches.rif.shared.RIF_COMPATIBILITY
import app.revanced.patches.rif.shared.commentVideoStreamsPatch

// The hook is in a shared patch, because full screen on an inline comment video needs it too.
@Suppress("unused")
val fixCommentVideoLinksPatch = bytecodePatch(
    name = "Fix comment video links",
    description = "Makes videos posted in comments play in rif's video player instead of failing to load.",
) {
    compatibleWith(*RIF_COMPATIBILITY)
    dependsOn(commentVideoStreamsPatch)
}
