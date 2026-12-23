package app.revanced.patches.rif.comments

import app.revanced.patcher.extensions.InstructionExtensions.addInstructions
import app.revanced.patcher.patch.BytecodePatchContext
import app.revanced.patcher.patch.PatchException
import app.revanced.patches.rif.shared.linkRouterFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val MEDIA_TOGGLE = "Lapp/revanced/extension/rif/MediaToggle;"
private const val BODY_LINK_SPAN = "Lcom/andrewshu/android/reddit/comments/spans/RedditBodyLinkSpan;"
private const val FRAGMENT_MANAGER = "Landroidx/fragment/app/FragmentManager;"

// MediaToggle.openLink's parameters: the link router's, with rif's own types as Object.
private val OPEN_PARAMS = listOf(
    "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/Object;", "Ljava/lang/String;",
    "Ljava/lang/String;", "Z", "Ljava/lang/Object;", "Ljava/lang/Object;",
    "Landroid/content/Context;", "Ljava/lang/Object;",
)

/**
 * Writes the extension stubs MediaToggle's open button uses, so it does what GO does in rif's link
 * popup (free l3.f / Platinum m3.f, onClick): its open-mode lookup, then the link router with the
 * FragmentManager the tapped link would use and the "from comments" source.
 */
internal fun BytecodePatchContext.writeMediaToggleStubs() {
    val router = linkRouterFingerprint.method
    val routerTypes = router.parameterTypes.map { it.toString() }
    val modeType = routerTypes[2]
    val sourceType = routerTypes[9]
    val routerRef = "${router.definingClass}->${router.name}(${routerTypes.joinToString("")})V"

    // InAppMediaPolicy.getExternalMode: the only public static (Uri, Context) -> open mode.
    val openMode = classes.flatMap { it.methods }.singleOrNull {
        AccessFlags.PUBLIC.isSet(it.accessFlags) && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.returnType == modeType &&
            it.parameterTypes.map(Any::toString) == listOf("Landroid/net/Uri;", "Landroid/content/Context;")
    } ?: throw PatchException("open mode lookup (Uri, Context)$modeType not found")

    // The popup's onClick (it routes the link, and toasts for COPY) passes the router one constant
    // of the source type.
    val popupClick = classes.filter { "Landroid/view/View\$OnClickListener;" in it.interfaces }
        .mapNotNull { c -> c.methods.firstOrNull { it.name == "onClick" && it.parameterTypes.size == 1 } }
        .singleOrNull { m ->
            val refs = m.implementation?.instructions
                ?.mapNotNull { (it as? ReferenceInstruction)?.reference?.toString() }.orEmpty()
            routerRef in refs && refs.any { it.startsWith("Landroid/widget/Toast;->makeText(") }
        } ?: throw PatchException("link popup's onClick not found")
    val source = popupClick.implementation!!.instructions
        .filter { it.opcode == Opcode.SGET_OBJECT }
        .map { (it as ReferenceInstruction).reference as FieldReference }
        .singleOrNull { it.type == sourceType }
        ?: throw PatchException("link popup's source constant not found")

    // RedditBodyLinkSpan's own FragmentManager lookup, in a package-private helper: made public.
    val lookup = classes.first { it.type == BODY_LINK_SPAN }.methods
        .flatMap { it.implementation?.instructions?.toList().orEmpty() }
        .filter { it.opcode == Opcode.INVOKE_STATIC }
        .map { (it as ReferenceInstruction).reference as MethodReference }
        .firstOrNull {
            it.returnType == FRAGMENT_MANAGER &&
                it.parameterTypes.map(Any::toString) == listOf("Landroid/view/View;")
        } ?: throw PatchException("link span's FragmentManager lookup not found")
    val lookupClass = classes.first { it.type == lookup.definingClass }
    if (!AccessFlags.PUBLIC.isSet(lookupClass.accessFlags)) {
        throw PatchException("${lookupClass.type} isn't public")
    }
    val lookupMethod = proxy(lookupClass).mutableClass.methods.first {
        it.name == lookup.name && it.returnType == FRAGMENT_MANAGER &&
            it.parameterTypes.map(Any::toString) == listOf("Landroid/view/View;")
    }
    lookupMethod.accessFlags = lookupMethod.accessFlags and
        (AccessFlags.PRIVATE.value or AccessFlags.PROTECTED.value).inv() or AccessFlags.PUBLIC.value

    val stubs = proxy(classes.first { it.type == MEDIA_TOGGLE }).mutableClass.methods
    fun write(name: String, smali: String) {
        val stub = stubs.firstOrNull { it.name == name } ?: throw PatchException("MediaToggle.$name not found")
        stub.addInstructions(0, smali)
    }

    val casts = routerTypes.indices.filter { routerTypes[it] != OPEN_PARAMS[it] }
        .joinToString("\n") { "check-cast p$it, ${routerTypes[it]}" }
    write("openLink", "$casts\ninvoke-static/range { p0 .. p9 }, $routerRef")
    // These two return through their first parameter's register: the stubs may have no locals.
    write(
        "openMode",
        """
            invoke-static { p0, p1 }, ${openMode.definingClass}->${openMode.name}(Landroid/net/Uri;Landroid/content/Context;)$modeType
            move-result-object p0
            return-object p0
        """,
    )
    write(
        "fragmentManager",
        """
            invoke-static { p0 }, ${lookup.definingClass}->${lookup.name}(Landroid/view/View;)$FRAGMENT_MANAGER
            move-result-object p0
            return-object p0
        """,
    )
    write("commentsSource", "sget-object v0, ${source.definingClass}->${source.name}:$sourceType\nreturn-object v0")
}
