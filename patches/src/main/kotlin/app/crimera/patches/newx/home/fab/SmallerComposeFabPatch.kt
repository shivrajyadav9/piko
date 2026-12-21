package app.crimera.patches.newx.home.fab

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val smallerComposeFabResourcesPatch =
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
                    "piko_my_patches_smaller_compose_fab_title" to "Smaller compose button",
                    "piko_my_patches_smaller_compose_fab_summary" to "Shrink the floating + compose button to 48dp",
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
val smallerComposeFabPatch =
    bytecodePatch(
        name = "Smaller compose button",
        description = "Shrinks the floating + compose button to 48dp with an on/off toggle inside My Patches in Piko Settings.",
    ) {
        compatibleWith(COMPATIBILITY_NEW_X)
        dependsOn(smallerComposeFabResourcesPatch)

        execute {
            var fabComposableRef: MethodReference? = null
            classDefForEach { cls ->
                if (fabComposableRef == null &&
                    cls.type.startsWith("Lcom/x/composer/fab/ui/") &&
                    "Lkotlin/jvm/functions/Function2;" in cls.interfaces &&
                    cls.instanceFields.any { it.type == "Landroidx/compose/ui/Modifier;" } &&
                    cls.instanceFields.any { it.type == "F" } &&
                    cls.instanceFields.any { it.type.startsWith("Lcom/x/icons/") } &&
                    cls.instanceFields.any { it.type.startsWith("Landroidx/compose/foundation/interaction/") }
                ) {
                    cls.methods.forEach { m ->
                        if (fabComposableRef == null && m.name == "invoke") {
                            m.implementation?.instructions?.forEach { insn ->
                                if (fabComposableRef == null && (insn.opcode == Opcode.INVOKE_STATIC || insn.opcode == Opcode.INVOKE_STATIC_RANGE)) {
                                    val ref = (insn as ReferenceInstruction).reference as? MethodReference
                                    if (ref != null &&
                                        ref.returnType == "V" &&
                                        ref.parameterTypes.any { it.toString() == "Landroidx/compose/runtime/Composer;" } &&
                                        ref.parameterTypes.any { it.toString() == "Landroidx/compose/ui/Modifier;" } &&
                                        ref.parameterTypes.any { it.toString().startsWith("Lcom/x/icons/") }
                                    ) {
                                        fabComposableRef = ref
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val ref = fabComposableRef
                ?: throw PatchException("SmallerComposeFabPatch: could not find compose FAB composable")

            val targetClassDef = classDefByOrNull(ref.definingClass)
                ?: throw PatchException("SmallerComposeFabPatch: could not resolve ${ref.definingClass}")
            val mutableCls = mutableClassDefBy(targetClassDef)
            val targetClassType = mutableCls.type
            val targetMethod = mutableCls.methods.firstOrNull {
                it.name == ref.name &&
                    it.returnType == ref.returnType &&
                    it.parameterTypes.map { p -> p.toString() } == ref.parameterTypes.map { p -> p.toString() }
            } ?: throw PatchException("SmallerComposeFabPatch: could not find FAB method ${ref.name}")

            val insns = targetMethod.implementation?.instructions?.toList()
                ?: throw PatchException("SmallerComposeFabPatch: FAB method has no implementation")

            var sizeIdx = -1
            var sizeReg = -1
            var origLit = 0
            for (i in 0 until insns.size - 1) {
                val cur = insns[i]
                val nxt = insns[i + 1]
                if (cur is NarrowLiteralInstruction && cur is OneRegisterInstruction && (nxt.opcode == Opcode.INVOKE_STATIC || nxt.opcode == Opcode.INVOKE_STATIC_RANGE)) {
                    val callRef = (nxt as ReferenceInstruction).reference as? MethodReference
                    val dpVal = java.lang.Float.intBitsToFloat(cur.narrowLiteral)
                    if (callRef != null &&
                        callRef.definingClass.startsWith("Landroidx/compose/foundation/layout/") &&
                        callRef.returnType == "Landroidx/compose/ui/Modifier;" &&
                        callRef.parameterTypes.size == 2 &&
                        callRef.parameterTypes[0].toString() == "Landroidx/compose/ui/Modifier;" &&
                        callRef.parameterTypes[1].toString() == "F" &&
                        dpVal in 52.0f..72.0f
                    ) {
                        sizeIdx = i
                        sizeReg = cur.registerA
                        origLit = cur.narrowLiteral
                        break
                    }
                }
            }
            if (sizeIdx < 0) {
                throw PatchException("SmallerComposeFabPatch: could not find FAB size Modifier call")
            }

            if (mutableCls.methods.none { it.name == "pikoIsSmallerComposeFabEnabled" }) {
                val helperMethod = ImmutableMethod(
                    targetClassType,
                    "pikoIsSmallerComposeFabEnabled",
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
                    const-string v0, "newx.my_patches.smaller_compose_fab"
                    const/4 v1, 0x1
                    invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                    move-result v0
                    return v0
                    """.trimIndent(),
                )
                helperMethod.removeInstruction(helperMethod.implementation!!.instructions.size - 1)
                mutableCls.methods.add(helperMethod)
            }

            val origConst = "const v$sizeReg, 0x${Integer.toHexString(origLit)}"
            targetMethod.addInstructions(
                sizeIdx + 1,
                """
                invoke-static {}, $targetClassType->pikoIsSmallerComposeFabEnabled()Z
                move-result v$sizeReg
                if-eqz v$sizeReg, :piko_fab_size_orig
                const/high16 v$sizeReg, 0x42400000
                goto :piko_fab_size_done
                :piko_fab_size_orig
                $origConst
                :piko_fab_size_done
                nop
                """.trimIndent(),
            )
        }

        finalize {
            classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
                val mutableReg = mutableClassDefBy(regDef)
                if (mutableReg.methods.none { it.name == "pikoRegisterSmallerComposeFabSettings" }) {
                    val regMethod = ImmutableMethod(
                        SETTINGS_REGISTRY,
                        "pikoRegisterSmallerComposeFabSettings",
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
                            const-string v1, "newx.my_patches.smaller_compose_fab"
                            const-string v2, "piko_my_patches_smaller_compose_fab_title"
                            const-string v3, "piko_my_patches_smaller_compose_fab_summary"
                            const/16 v4, 0x64
                            invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                            const-string v0, "newx.my_patches.smaller_compose_fab"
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
                            "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterSmallerComposeFabSettings()V",
                        )
                    }
                }
            }
        }
    }
