package app.crimera.patches.instagram.feed

import app.crimera.patches.instagram.utils.Constants.COMPATIBILITY_INSTAGRAM
import app.crimera.patches.instagram.utils.SCREEN_BUILDER_CLASS
import app.crimera.patches.instagram.utils.addInstagramBooleanSettingHelpers
import app.crimera.patches.instagram.utils.registerMyPatchesToggle
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

private const val WINDOW_CLASS = "Landroid/view/Window;"
private const val LAYOUT_PARAMS_CLASS = "Landroid/view/WindowManager\$LayoutParams;"
private const val DISPLAY_CLASS = "Landroid/view/Display;"
private const val HDR_CAPS_CLASS = "Landroid/view/Display\$HdrCapabilities;"
private const val CONFIG_CLASS = "Landroid/content/res/Configuration;"
private const val MEDIA_CODEC_CLASS = "Landroid/media/MediaCodec;"
private const val MEDIA_FORMAT_CLASS = "Landroid/media/MediaFormat;"
private const val SURFACE_CLASS = "Landroid/view/Surface;"
private const val MEDIA_CRYPTO_CLASS = "Landroid/media/MediaCrypto;"

@Suppress("unused")
val fixVideoColorTintPatch =
    bytecodePatch(
        name = "Fix pinkish video & disable HDR",
        description = "Forces SDR window color mode and disables HDR display detection so Reels and video Stories do not render with a pinkish tint.",
    ) {
        compatibleWith(COMPATIBILITY_INSTAGRAM)

        execute {
            val helperDef =
                classDefByOrNull(SCREEN_BUILDER_CLASS)
                    ?: throw PatchException("FixVideoColorTintPatch: ScreenBuilder class not found")
            val helperClass = mutableClassDefBy(helperDef)
            val publicStatic = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value

            addInstagramBooleanSettingHelpers(
                helperClass,
                "pikoFixVideoColorTintSetting",
                "pikoGetFixVideoColorTintSetting",
                "pikoIsFixVideoColorTintEnabled",
                "piko_fix_video_color_tint",
                defaultValue = true,
                restartRequired = true,
            )

            fun addWrapper(
                name: String,
                params: List<String>,
                returnType: String,
                registerCount: Int,
                smali: String,
            ) {
                if (helperClass.methods.any { it.name == name }) return
                val m =
                    ImmutableMethod(
                        SCREEN_BUILDER_CLASS,
                        name,
                        params.map { ImmutableMethodParameter(it, null, null) },
                        returnType,
                        publicStatic,
                        null,
                        null,
                        ImmutableMethodImplementation(
                            registerCount,
                            listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                            null,
                            null,
                        ),
                    ).toMutable()
                m.addInstructions(0, smali)
                m.removeInstruction(m.implementation!!.instructions.size - 1)
                helperClass.methods.add(m)
            }

            addWrapper(
                name = "pikoSetWindowColorMode",
                params = listOf(WINDOW_CLASS, "I"),
                returnType = "V",
                registerCount = 3,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :call
                    const/4 p1, 0x0
                    :call
                    invoke-virtual {p0, p1}, $WINDOW_CLASS->setColorMode(I)V
                    return-void
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoSetLayoutParamsColorMode",
                params = listOf(LAYOUT_PARAMS_CLASS, "I"),
                returnType = "V",
                registerCount = 3,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :call
                    const/4 p1, 0x0
                    :call
                    invoke-virtual {p0, p1}, $LAYOUT_PARAMS_CLASS->setColorMode(I)V
                    return-void
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoPutLayoutParamsColorMode",
                params = listOf(LAYOUT_PARAMS_CLASS, "I"),
                returnType = "V",
                registerCount = 3,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :put
                    const/4 p1, 0x0
                    :put
                    iput p1, p0, $LAYOUT_PARAMS_CLASS->colorMode:I
                    return-void
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoDisplayIsHdr",
                params = listOf(DISPLAY_CLASS),
                returnType = "Z",
                registerCount = 2,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :orig
                    const/4 v0, 0x0
                    return v0
                    :orig
                    invoke-virtual {p0}, $DISPLAY_CLASS->isHdr()Z
                    move-result v0
                    return v0
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoConfigIsScreenHdr",
                params = listOf(CONFIG_CLASS),
                returnType = "Z",
                registerCount = 2,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :orig
                    const/4 v0, 0x0
                    return v0
                    :orig
                    invoke-virtual {p0}, $CONFIG_CLASS->isScreenHdr()Z
                    move-result v0
                    return v0
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoConfigIsScreenWideColorGamut",
                params = listOf(CONFIG_CLASS),
                returnType = "Z",
                registerCount = 2,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :orig
                    const/4 v0, 0x0
                    return v0
                    :orig
                    invoke-virtual {p0}, $CONFIG_CLASS->isScreenWideColorGamut()Z
                    move-result v0
                    return v0
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoGetSupportedHdrTypes",
                params = listOf(HDR_CAPS_CLASS),
                returnType = "[I",
                registerCount = 2,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :orig
                    const/4 v0, 0x0
                    new-array v0, v0, [I
                    return-object v0
                    :orig
                    invoke-virtual {p0}, $HDR_CAPS_CLASS->getSupportedHdrTypes()[I
                    move-result-object v0
                    return-object v0
                """.trimIndent(),
            )

            addWrapper(
                name = "pikoConfigureMediaCodec",
                params = listOf(MEDIA_CODEC_CLASS, MEDIA_FORMAT_CLASS, SURFACE_CLASS, MEDIA_CRYPTO_CLASS, "I"),
                returnType = "V",
                registerCount = 8,
                smali = """
                    invoke-static {}, $SCREEN_BUILDER_CLASS->pikoIsFixVideoColorTintEnabled()Z
                    move-result v0
                    if-eqz v0, :call
                    if-eqz p1, :call
                    if-eqz p2, :call
                    const-string v0, "color-transfer-request"
                    const/4 v1, 0x3
                    invoke-virtual {p1, v0, v1}, $MEDIA_FORMAT_CLASS->setInteger(Ljava/lang/String;I)V
                    const-string v0, "color-transfer"
                    invoke-virtual {p1, v0}, $MEDIA_FORMAT_CLASS->containsKey(Ljava/lang/String;)Z
                    move-result v2
                    if-eqz v2, :check_std
                    invoke-virtual {p1, v0}, $MEDIA_FORMAT_CLASS->getInteger(Ljava/lang/String;)I
                    move-result v2
                    const/4 v1, 0x6
                    if-lt v2, v1, :check_std
                    const/4 v1, 0x3
                    invoke-virtual {p1, v0, v1}, $MEDIA_FORMAT_CLASS->setInteger(Ljava/lang/String;I)V
                    :check_std
                    const-string v0, "color-standard"
                    invoke-virtual {p1, v0}, $MEDIA_FORMAT_CLASS->containsKey(Ljava/lang/String;)Z
                    move-result v2
                    if-eqz v2, :call
                    invoke-virtual {p1, v0}, $MEDIA_FORMAT_CLASS->getInteger(Ljava/lang/String;)I
                    move-result v2
                    const/4 v1, 0x6
                    if-ne v2, v1, :call
                    const/4 v1, 0x1
                    invoke-virtual {p1, v0, v1}, $MEDIA_FORMAT_CLASS->setInteger(Ljava/lang/String;I)V
                    :call
                    invoke-virtual/range {p0 .. p4}, $MEDIA_CODEC_CLASS->configure($MEDIA_FORMAT_CLASS$SURFACE_CLASS$MEDIA_CRYPTO_CLASS${"I"})V
                    return-void
                """.trimIndent(),
            )

            var hookedCount = 0
            classDefForEach { cls ->
                if (cls.type.startsWith("Lapp/morphe/extension/")) return@classDefForEach

                var mutableCls: app.morphe.patcher.util.proxy.mutableTypes.MutableClass? = null
                for (m in cls.methods) {
                    val insns = m.implementation?.instructions?.toList() ?: continue
                    val replacements = mutableListOf<Pair<Int, String>>()

                    for (idx in insns.indices) {
                        val insn = insns[idx]
                        when (insn.opcode) {
                            Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE -> {
                                val ref = (insn as ReferenceInstruction).reference as? MethodReference ?: continue
                                val isRange = insn.opcode == Opcode.INVOKE_VIRTUAL_RANGE

                                fun singleArgCall(helperName: String, recv: String, ret: String): String =
                                    if (isRange) {
                                        val r0 = (insn as RegisterRangeInstruction).startRegister
                                        "invoke-static/range {v$r0 .. v$r0}, $SCREEN_BUILDER_CLASS->$helperName($recv)$ret"
                                    } else {
                                        val r0 = (insn as FiveRegisterInstruction).registerC
                                        "invoke-static {v$r0}, $SCREEN_BUILDER_CLASS->$helperName($recv)$ret"
                                    }

                                fun twoArgCall(helperName: String, recv: String): String =
                                    if (isRange) {
                                        val s = (insn as RegisterRangeInstruction).startRegister
                                        "invoke-static/range {v$s .. v${s + 1}}, $SCREEN_BUILDER_CLASS->$helperName(${recv}I)V"
                                    } else {
                                        val fi = insn as FiveRegisterInstruction
                                        "invoke-static {v${fi.registerC}, v${fi.registerD}}, $SCREEN_BUILDER_CLASS->$helperName(${recv}I)V"
                                    }

                                when {
                                    ref.definingClass == WINDOW_CLASS && ref.name == "setColorMode" && ref.parameterTypes.map { it.toString() } == listOf("I") ->
                                        replacements.add(idx to twoArgCall("pikoSetWindowColorMode", WINDOW_CLASS))
                                    ref.definingClass == LAYOUT_PARAMS_CLASS && ref.name == "setColorMode" && ref.parameterTypes.map { it.toString() } == listOf("I") ->
                                        replacements.add(idx to twoArgCall("pikoSetLayoutParamsColorMode", LAYOUT_PARAMS_CLASS))
                                    ref.definingClass == DISPLAY_CLASS && ref.name == "isHdr" && ref.parameterTypes.isEmpty() ->
                                        replacements.add(idx to singleArgCall("pikoDisplayIsHdr", DISPLAY_CLASS, "Z"))
                                    ref.definingClass == CONFIG_CLASS && ref.name == "isScreenHdr" && ref.parameterTypes.isEmpty() ->
                                        replacements.add(idx to singleArgCall("pikoConfigIsScreenHdr", CONFIG_CLASS, "Z"))
                                    ref.definingClass == CONFIG_CLASS && ref.name == "isScreenWideColorGamut" && ref.parameterTypes.isEmpty() ->
                                        replacements.add(idx to singleArgCall("pikoConfigIsScreenWideColorGamut", CONFIG_CLASS, "Z"))
                                    ref.definingClass == HDR_CAPS_CLASS && ref.name == "getSupportedHdrTypes" && ref.parameterTypes.isEmpty() ->
                                        replacements.add(idx to singleArgCall("pikoGetSupportedHdrTypes", HDR_CAPS_CLASS, "[I"))
                                    ref.definingClass == MEDIA_CODEC_CLASS && ref.name == "configure" && ref.parameterTypes.map { it.toString() } == listOf(MEDIA_FORMAT_CLASS, SURFACE_CLASS, MEDIA_CRYPTO_CLASS, "I") ->
                                        replacements.add(
                                            idx to if (isRange) {
                                                val s = (insn as RegisterRangeInstruction).startRegister
                                                "invoke-static/range {v$s .. v${s + 4}}, $SCREEN_BUILDER_CLASS->pikoConfigureMediaCodec($MEDIA_CODEC_CLASS$MEDIA_FORMAT_CLASS$SURFACE_CLASS$MEDIA_CRYPTO_CLASS${"I"})V"
                                            } else {
                                                val fi = insn as FiveRegisterInstruction
                                                "invoke-static {v${fi.registerC}, v${fi.registerD}, v${fi.registerE}, v${fi.registerF}, v${fi.registerG}}, $SCREEN_BUILDER_CLASS->pikoConfigureMediaCodec($MEDIA_CODEC_CLASS$MEDIA_FORMAT_CLASS$SURFACE_CLASS$MEDIA_CRYPTO_CLASS${"I"})V"
                                            },
                                        )
                                }
                            }
                            Opcode.IPUT -> {
                                val fRef = (insn as ReferenceInstruction).reference as? FieldReference ?: continue
                                if (fRef.definingClass == LAYOUT_PARAMS_CLASS && fRef.name == "colorMode" && fRef.type == "I") {
                                    val ti = insn as TwoRegisterInstruction
                                    replacements.add(
                                        idx to "invoke-static {v${ti.registerB}, v${ti.registerA}}, $SCREEN_BUILDER_CLASS->pikoPutLayoutParamsColorMode(${LAYOUT_PARAMS_CLASS}I)V",
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }

                    if (replacements.isNotEmpty()) {
                        val mc = mutableCls ?: mutableClassDefBy(cls).also { mutableCls = it }
                        val mm = mc.methods.first {
                            it.name == m.name &&
                                it.returnType == m.returnType &&
                                it.parameterTypes == m.parameterTypes
                        }
                        for ((idx, smali) in replacements) {
                            mm.replaceInstruction(idx, smali)
                            hookedCount++
                        }
                    }
                }
            }

            if (hookedCount == 0) {
                throw PatchException("FixVideoColorTintPatch: no HDR/colorMode call sites found")
            }
        }

        finalize {
            registerMyPatchesToggle(
                "pikoAddFixVideoColorTintToggle",
                "Fix pinkish video & disable HDR",
                "Forces SDR color mode and disables HDR display detection in Reels and Stories",
                SCREEN_BUILDER_CLASS,
                "pikoGetFixVideoColorTintSetting",
            )
        }
    }
