package app.crimera.patches.newx.timeline

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val disableNestedQuotePreviewResourcesPatch =
    resourcePatch {
        execute {
            document("res/values/strings.xml").use { document ->
                val resources = document.getElementsByTagName("resources").item(0)
                val existingNames = mutableSetOf<String>()
                val nodes = document.getElementsByTagName("string")
                for (i in 0 until nodes.length) {
                    val attr = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
                    if (attr != null) existingNames.add(attr)
                }
                listOf(
                    "piko_my_patches_category_title" to "My Patches",
                    "piko_my_patches_category_summary" to "Custom patches",
                    "piko_my_patches_disable_nested_quote_preview_title" to "Disable nested quote preview",
                    "piko_my_patches_disable_nested_quote_preview_summary" to "Hide nested quote tweet previews in timelines",
                ).forEach { (name, value) ->
                    if (name in existingNames) return@forEach
                    val stringElement = document.createElement("string")
                    stringElement.setAttribute("name", name)
                    stringElement.textContent = value
                    resources.appendChild(stringElement)
                }
            }
        }
    }

@Suppress("unused")
val disableNestedQuotePreviewPatch =
    bytecodePatch(
        name = "Disable nested quote preview",
        description = "Disables nested quote tweet previews in timelines with an on/off toggle inside My Patches in Piko Settings.",
    ) {
        compatibleWith(COMPATIBILITY_NEW_X)
        dependsOn(disableNestedQuotePreviewResourcesPatch)

        execute {
            var targetClassDef: ClassDef? = null
            classDefForEach { cls ->
                if (targetClassDef == null && cls.type.startsWith("Lcom/x/urt/items/post/quote/nested/")) {
                    val matches = cls.methods.any { m ->
                        m.implementation?.instructions?.any { insn ->
                            insn.opcode == Opcode.CONST_STRING &&
                                ((insn as ReferenceInstruction).reference as? StringReference)?.string ==
                                "android_ui_nested_quote_tweet_preview_variant"
                        } == true
                    }
                    if (matches) targetClassDef = cls
                }
            }

            val mutableCls = mutableClassDefBy(
                targetClassDef ?: throw PatchException("DisableNestedQuotePreviewPatch: could not find nested quote preview class"),
            )
            val targetClassType = mutableCls.type
            val targetMethod = mutableCls.methods.firstOrNull {
                (it.accessFlags and AccessFlags.STATIC.value) != 0 &&
                    it.returnType == "Z" &&
                    it.implementation != null
            } ?: throw PatchException("DisableNestedQuotePreviewPatch: could not find nested quote eligibility method")

            val helperMethod = ImmutableMethod(
                targetClassType,
                "pikoIsDisableNestedQuotePreviewEnabled",
                emptyList(),
                "Z",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
            ).toMutable()
            helperMethod.addInstructions(
                0,
                """
                const-string v0, "newx.my_patches.disable_nested_quote_preview"
                const/4 v1, 0x1
                invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                move-result v0
                return v0
                """.trimIndent(),
            )
            helperMethod.removeInstruction(helperMethod.implementation!!.instructions.size - 1)
            mutableCls.methods.add(helperMethod)

            targetMethod.addInstructions(
                0,
                """
                invoke-static {}, $targetClassType->pikoIsDisableNestedQuotePreviewEnabled()Z
                move-result v0
                if-eqz v0, :piko_keep_nested_quote
                const/4 v0, 0x0
                return v0
                :piko_keep_nested_quote
                nop
                """.trimIndent(),
            )
        }

        finalize {
            classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
                val mutableReg = mutableClassDefBy(regDef)
                if (mutableReg.methods.none { it.name == "pikoRegisterDisableNestedQuotePreviewSettings" }) {
                    val regMethod = ImmutableMethod(
                        SETTINGS_REGISTRY,
                        "pikoRegisterDisableNestedQuotePreviewSettings",
                        emptyList(),
                        "V",
                        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                        null,
                        null,
                        ImmutableMethodImplementation(6, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
                    ).toMutable()
                    regMethod.addInstructions(
                        0,
                        """
                            const-string v0, "newx.my_patches"
                            const-string v1, "piko_my_patches_category_title"
                            const-string v2, "piko_my_patches_category_summary"
                            const-string v3, "ic_vector_wrench"
                            const/16 v4, 0x32
                            invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerCategory(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                            const-string v0, "newx.my_patches"
                            const-string v1, "newx.my_patches.disable_nested_quote_preview"
                            const-string v2, "piko_my_patches_disable_nested_quote_preview_title"
                            const-string v3, "piko_my_patches_disable_nested_quote_preview_summary"
                            const/16 v4, 0x50
                            invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                            const-string v0, "newx.my_patches.disable_nested_quote_preview"
                            const/4 v1, 0x1
                            const/4 v2, 0x0
                            invoke-static {v0, v1, v2}, $SETTINGS_REGISTRY->configureToggle(Ljava/lang/String;ZZ)V
                            return-void
                        """.trimIndent(),
                    )
                    regMethod.removeInstruction(regMethod.implementation!!.instructions.size - 1)
                    mutableReg.methods.add(regMethod)
                }
            }
            classDefByOrNull(BUILT_IN_SETTINGS)?.let { builtInDef ->
                val mutableBuiltIn = mutableClassDefBy(builtInDef)
                val registerMethod = mutableBuiltIn.methods
                    .firstOrNull { it.name == "register" && it.parameters.isEmpty() }
                if (registerMethod != null) {
                    val insns = registerMethod.implementation!!.instructions
                    val lastReturnIndex = insns.indexOfLast { it.opcode == Opcode.RETURN_VOID }
                    if (lastReturnIndex >= 0) {
                        registerMethod.addInstructions(
                            lastReturnIndex,
                            "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterDisableNestedQuotePreviewSettings()V",
                        )
                    }
                }
            }
        }
    }
