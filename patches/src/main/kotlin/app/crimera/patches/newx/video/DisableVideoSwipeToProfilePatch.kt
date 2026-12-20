package app.crimera.patches.newx.video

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
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"
private const val POINTER_INPUT_HANDLER = "Landroidx/compose/ui/input/pointer/PointerInputEventHandler;"

private val disableVideoSwipeToProfileResourcesPatch =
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
                    "piko_my_patches_disable_video_swipe_to_profile_title" to "Disable swipe video for profile",
                    "piko_my_patches_disable_video_swipe_to_profile_summary" to "Disable horizontal swipe-to-profile gesture in the video player",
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
val disableVideoSwipeToProfilePatch =
    bytecodePatch(
        name = "Disable swipe video for profile",
        description = "Disables the horizontal swipe-to-profile gesture in the immersive video player with an on/off toggle inside My Patches in Piko Settings.",
    ) {
        compatibleWith(COMPATIBILITY_NEW_X)
        dependsOn(disableVideoSwipeToProfileResourcesPatch)

        execute {
            val expectedParams = listOf(
                "Landroidx/compose/ui/Modifier;",
                "Lkotlin/jvm/functions/Function0;",
                "Lkotlin/jvm/functions/Function0;",
                "Z",
                "Lkotlin/jvm/functions/Function1;",
                "Lkotlin/jvm/functions/Function1;",
                "Lkotlin/jvm/functions/Function0;",
                "Landroidx/compose/runtime/Composer;",
            )
            var targetClassDef: ClassDef? = null
            var targetMethodName: String? = null
            classDefForEach { cls ->
                if (targetClassDef == null && cls.type.startsWith("Lcom/x/video/tab/")) {
                    cls.methods.forEach { m ->
                        if (targetClassDef == null &&
                            (m.accessFlags and AccessFlags.STATIC.value) != 0 &&
                            m.returnType == "Landroidx/compose/ui/Modifier;" &&
                            m.parameters.map { it.type } == expectedParams &&
                            m.implementation?.instructions?.any { insn ->
                                val ref = (insn as? ReferenceInstruction)?.reference
                                (ref as? TypeReference)?.type == POINTER_INPUT_HANDLER ||
                                    (ref as? MethodReference)?.parameterTypes?.any { it.toString() == POINTER_INPUT_HANDLER } == true
                            } == true
                        ) {
                            targetClassDef = cls
                            targetMethodName = m.name
                        }
                    }
                }
            }

            val mutableCls = mutableClassDefBy(
                targetClassDef ?: throw PatchException("DisableVideoSwipeToProfilePatch: could not find swipe-to-profile modifier"),
            )
            val targetClassType = mutableCls.type
            val targetMethod = mutableCls.methods.first {
                it.name == targetMethodName &&
                    it.returnType == "Landroidx/compose/ui/Modifier;" &&
                    it.parameters.map { p -> p.type } == expectedParams
            }

            val helperMethod = ImmutableMethod(
                targetClassType,
                "pikoIsDisableVideoSwipeToProfileEnabled",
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
                const-string v0, "newx.my_patches.disable_video_swipe_to_profile"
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
                invoke-static {}, $targetClassType->pikoIsDisableVideoSwipeToProfileEnabled()Z
                move-result v0
                if-eqz v0, :piko_keep_video_swipe
                const/16 p3, 0x0
                :piko_keep_video_swipe
                nop
                """.trimIndent(),
            )
        }

        finalize {
            classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
                val mutableReg = mutableClassDefBy(regDef)
                if (mutableReg.methods.none { it.name == "pikoRegisterDisableVideoSwipeToProfileSettings" }) {
                    val regMethod = ImmutableMethod(
                        SETTINGS_REGISTRY,
                        "pikoRegisterDisableVideoSwipeToProfileSettings",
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
                            const-string v1, "newx.my_patches.disable_video_swipe_to_profile"
                            const-string v2, "piko_my_patches_disable_video_swipe_to_profile_title"
                            const-string v3, "piko_my_patches_disable_video_swipe_to_profile_summary"
                            const/16 v4, 0x5a
                            invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                            const-string v0, "newx.my_patches.disable_video_swipe_to_profile"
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
                            "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterDisableVideoSwipeToProfileSettings()V",
                        )
                    }
                }
            }
        }
    }
