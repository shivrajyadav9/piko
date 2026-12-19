package app.crimera.patches.newx.drawer

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.PackedSwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import org.w3c.dom.Element

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val drawerPikoSettingsIconResourcesPatch = resourcePatch {
    execute {
        document("res/values/strings.xml").use { doc ->
            val resources = doc.getElementsByTagName("resources").item(0)
            val existingNames = mutableSetOf<String>()
            val existing = doc.getElementsByTagName("string")
            for (i in 0 until existing.length) {
                (existing.item(i) as? Element)?.getAttribute("name")?.let { existingNames.add(it) }
            }
            fun addStringIfMissing(name: String, value: String) {
                if (!existingNames.add(name)) return
                val el = doc.createElement("string")
                el.setAttribute("name", name)
                el.textContent = value
                resources.appendChild(el)
            }

            addStringIfMissing("piko_my_patches_category_title", "My Patches")
            addStringIfMissing("piko_my_patches_category_summary", "Custom patches")
            addStringIfMissing("piko_my_patches_drawer_piko_icon_title", "Drawer Piko settings icon")
            addStringIfMissing(
                "piko_my_patches_drawer_piko_icon_summary",
                "Show the Piko Settings gear icon at the bottom-right of the side drawer",
            )
        }
    }
}

@Suppress("unused")
val drawerPikoSettingsIconPatch = bytecodePatch(
    name = "Drawer Piko settings icon",
    description = "Moves Piko Settings from the drawer footer list to a bottom-right Piko gear icon with balanced left/right margins, keeping Explore's normal gear icon untouched.",
) {
    compatibleWith(COMPATIBILITY_NEW_X)
    dependsOn(drawerPikoSettingsIconResourcesPatch)

    execute {
        // 1. Dynamically find the Moon button composable in com/x/main/drawer/
        var moonClassDef: ClassDef? = null
        var moonMethodName: String? = null
        var iconButtonRef: MethodReference? = null

        fun isIconButtonCall(ref: MethodReference): Boolean =
            ref.definingClass.startsWith("Landroidx/compose/material3/") &&
                ref.returnType == "V" &&
                ref.parameterTypes.size == 9 &&
                ref.parameterTypes[0].toString() == "Lkotlin/jvm/functions/Function0;" &&
                ref.parameterTypes[1].toString() == "Landroidx/compose/ui/Modifier;" &&
                ref.parameterTypes[2].toString() == "Z" &&
                ref.parameterTypes[5].toString() == "Lkotlin/jvm/functions/Function2;" &&
                ref.parameterTypes[6].toString() == "Landroidx/compose/runtime/Composer;"

        classDefForEach { cls ->
            if (moonClassDef == null && cls.type.startsWith("Lcom/x/main/drawer/")) {
                for (m in cls.methods) {
                    if (m.returnType == "V" &&
                        m.parameters.map { it.type } == listOf(
                            "I",
                            "Landroidx/compose/runtime/Composer;",
                            "Landroidx/compose/ui/Modifier;",
                            "Lkotlin/jvm/functions/Function0;",
                        )
                    ) {
                        val insns = m.implementation?.instructions ?: continue
                        val hasThemeRef = insns.any { insn ->
                            insn.opcode == Opcode.SGET_OBJECT &&
                                (insn as ReferenceInstruction).reference.toString().let {
                                    it.contains("Lcom/x/android/theme/api/") || it.contains("Lcom/x/xds/core/")
                        }
                        }
                        val b0Ref = insns.firstOrNull { insn ->
                            insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                                ((insn as ReferenceInstruction).reference as? MethodReference)?.let(::isIconButtonCall) == true
                        }?.let { (it as ReferenceInstruction).reference as MethodReference }
                        if (hasThemeRef && b0Ref != null) {
                            moonClassDef = cls
                            moonMethodName = m.name
                            iconButtonRef = b0Ref
                            break
                        }
                    }
                }
            }
        }

        val resolvedMoonClassDef = moonClassDef
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find drawer moon button composable")
        val resolvedIconButtonRef = iconButtonRef
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find Material3 IconButton call")
        val drawerClass = mutableClassDefBy(resolvedMoonClassDef)
        val method = drawerClass.methods.first {
            it.name == moonMethodName &&
                it.parameters.map { p -> p.type } == listOf(
                    "I",
                    "Landroidx/compose/runtime/Composer;",
                    "Landroidx/compose/ui/Modifier;",
                    "Lkotlin/jvm/functions/Function0;",
                )
        }

        val moonInsns = method.implementation!!.instructions.toList()
        val b0Index = moonInsns.indexOfFirst { insn ->
            insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                ((insn as ReferenceInstruction).reference as? MethodReference)?.let {
                    it.definingClass == resolvedIconButtonRef.definingClass && it.name == resolvedIconButtonRef.name
                } == true
        }
        if (b0Index == -1) throw PatchException("DrawerPikoSettingsIconPatch: IconButton call missing in moon method")

        // 2. Dynamically extract Modifier.Companion, rememberComposableLambda, and navbars lambda class from moonMethod
        val modifierCompanionRef = moonInsns.take(b0Index).lastOrNull { insn ->
            insn.opcode == Opcode.SGET_OBJECT &&
                ((insn as ReferenceInstruction).reference as? FieldReference)?.let {
                    it.definingClass.startsWith("Landroidx/compose/ui/") && it.type == it.definingClass
                } == true
        }?.let { (it as ReferenceInstruction).reference as FieldReference }
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find Modifier.Companion")

        val rememberLambdaRef = moonInsns.take(b0Index).lastOrNull { insn ->
            insn.opcode == Opcode.INVOKE_STATIC &&
                ((insn as ReferenceInstruction).reference as? MethodReference)?.let {
                    it.definingClass.startsWith("Landroidx/compose/runtime/internal/") &&
                        it.parameterTypes.size == 3 &&
                        it.parameterTypes[0].toString() == "I" &&
                        it.parameterTypes[1].toString() == "Lkotlin/Function;" &&
                        it.parameterTypes[2].toString() == "Landroidx/compose/runtime/Composer;"
                } == true
        }?.let { (it as ReferenceInstruction).reference as MethodReference }
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find rememberComposableLambda")

        val navInitRef = moonInsns.take(b0Index).lastOrNull { insn ->
            insn.opcode == Opcode.INVOKE_DIRECT &&
                ((insn as ReferenceInstruction).reference as? MethodReference)?.let {
                    it.name == "<init>" &&
                        it.parameterTypes.size == 2 &&
                        it.parameterTypes[0].toString() == "Z" &&
                        it.parameterTypes[1].toString() == "B"
                } == true
        }?.let { (it as ReferenceInstruction).reference as MethodReference }
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find navbar icon lambda <init>(ZB)V")

        val navClassDef = classDefByOrNull(navInitRef.definingClass)
            ?: throw PatchException("DrawerPikoSettingsIconPatch: navbar class ${navInitRef.definingClass} not found")
        val navClass = mutableClassDefBy(navClassDef)
        val navMethod = navClass.methods.first {
            it.name == "invoke" &&
                it.returnType == "Ljava/lang/Object;" &&
                it.parameters.size == 2
        }

        // 3. Dynamically find the Gear icon field (e.g. Lcom/x/icons/a;->Ja:Lcom/x/icons/b;) AND its switch case byte in navMethod
        val navInsns = navMethod.implementation!!.instructions.toList()
        var gearSgetIndex = -1
        var gearIconFieldRef: FieldReference? = null
        for (i in navInsns.indices) {
            val insn = navInsns[i]
            if (insn.opcode == Opcode.SGET_OBJECT) {
                val fRef = (insn as ReferenceInstruction).reference as? FieldReference ?: continue
                if (fRef.type == "Lcom/x/icons/b;" && fRef.definingClass.startsWith("Lcom/x/icons/")) {
                    val hasRotate90 = (maxOf(0, i - 25) until i).any { k ->
                        val prev = navInsns[k]
                        prev is NarrowLiteralInstruction && prev.narrowLiteral == 0x42b40000
                    }
                    if (hasRotate90) continue
                    // Gear icon case draws the icon via invoke-static/range and immediately checks `if-eqz` for the badge dot
                           for (j in i + 1 until minOf(navInsns.size - 1, i + 12)) {
                               val next = navInsns[j]
                               if (next.opcode == Opcode.INVOKE_STATIC_RANGE) {
                                   val mRef = (next as ReferenceInstruction).reference as? MethodReference
                                   if (mRef != null && mRef.parameterTypes.firstOrNull()?.toString() == "Lcom/x/icons/b;") {
                                       if (navInsns[j + 1].opcode == Opcode.IF_EQZ) {
                                           gearSgetIndex = i
                                           gearIconFieldRef = fRef
                                       }
                                       break
                                   }
                               }
                           }
                           if (gearIconFieldRef != null) break
                }
            }
        }
        val resolvedGearIconRef = gearIconFieldRef
            ?: throw PatchException("DrawerPikoSettingsIconPatch: could not find gear icon field in ${navClass.type}")

        // Compute the packed-switch case byte that reaches gearSgetIndex
        var gearCaseByte = 4
        var codeOffset = 0
        val insnOffsets = IntArray(navInsns.size)
        for (i in navInsns.indices) {
            insnOffsets[i] = codeOffset
            codeOffset += navInsns[i].codeUnits
        }
        val switchIdx = navInsns.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH }
        if (switchIdx != -1) {
            val switchOffset = insnOffsets[switchIdx]
            val payloadOffset = switchOffset + (navInsns[switchIdx] as OffsetInstruction).codeOffset
            val payload = navInsns.indices.firstOrNull { insnOffsets[it] == payloadOffset }
                ?.let { navInsns[it] as? PackedSwitchPayload }
            if (payload != null) {
                val targetOff = insnOffsets[gearSgetIndex]
                var bestKey = -1
                var bestTarget = -1
                for (el in payload.switchElements) {
                    val caseTarget = switchOffset + el.offset
                    if (caseTarget <= targetOff && caseTarget > bestTarget) {
                        bestTarget = caseTarget
                        bestKey = el.key
                    }
                }
                if (bestKey >= 0) {
                    gearCaseByte = bestKey
                }
            }
        }

        // 4. Tag field on navClass via instanceFields (never .fields)
        if (navClass.instanceFields.none { it.name == "pikoUsePikoIcon" }) {
            navClass.instanceFields.add(
                ImmutableField(
                    navClass.type,
                    "pikoUsePikoIcon",
                    "Z",
                    AccessFlags.PUBLIC.value,
                    null,
                    null,
                    null,
                ).toMutable(),
            )
        }

        val iconButtonParamSig = resolvedIconButtonRef.parameterTypes.joinToString("")

        // 5. Helper method to render the Piko gear IconButton inside the same Row
        val helperMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoDrawerGear",
                listOf(ImmutableMethodParameter("Landroidx/compose/runtime/Composer;", null, null)),
                "V",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    13,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ),
        )
        helperMethod.addInstructions(
            0,
            """
                invoke-static {}, ${drawerClass.type}->pikoIsDrawerPikoIconEnabled()Z
                move-result v0
                if-nez v0, :piko_drawer_gear_enabled
                return-void
                :piko_drawer_gear_enabled
                new-instance v0, ${navClass.type}
                const/4 v1, 0x0
                const/16 v2, 0x${gearCaseByte.toString(16)}
                invoke-direct {v0, v1, v2}, ${navClass.type}-><init>(ZB)V
                const/4 v1, 0x1
                iput-boolean v1, v0, ${navClass.type}->pikoUsePikoIcon:Z
                const v1, 0x6704e102
                invoke-static {v1, v0, p0}, ${rememberLambdaRef.definingClass}->${rememberLambdaRef.name}(ILkotlin/Function;Landroidx/compose/runtime/Composer;)${rememberLambdaRef.returnType}
                move-result-object v5
                invoke-static {}, Lapp/morphe/extension/newx/settings/ComposeSettingsHook;->getSettingsClickHandler()Lkotlin/jvm/functions/Function0;
                move-result-object v0
                if-eqz v0, :piko_skip
                sget-object v1, ${modifierCompanionRef.definingClass}->${modifierCompanionRef.name}:${modifierCompanionRef.type}
                const/4 v2, 0x0
                const/4 v3, 0x0
                const/4 v4, 0x0
                move-object v6, p0
                const/high16 v7, 0x180000
                const/16 v8, 0x3c
                invoke-static/range {v0 .. v8}, ${resolvedIconButtonRef.definingClass}->${resolvedIconButtonRef.name}($iconButtonParamSig)V
                :piko_skip
                nop
            """,
        )
        drawerClass.methods.add(helperMethod)

        // Call pikoDrawerGear(composer) right after the Moon IconButton
        val composerReg = (method.getInstruction(b0Index) as RegisterRangeInstruction).startRegister + 6
        method.addInstructions(
            b0Index + 1,
            """
                invoke-static/range {v$composerReg .. v$composerReg}, ${drawerClass.type}->pikoDrawerGear(Landroidx/compose/runtime/Composer;)V
            """,
        )

        // 6. Resolve Piko P-gear icon ONLY when navClass.pikoUsePikoIcon == true
        val iconHelperMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoGetDrawerIcon",
                listOf(ImmutableMethodParameter(navClass.type, null, null)),
                "Lcom/x/icons/b;",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    4,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ),
        )
        iconHelperMethod.addInstructions(
            0,
            """
                iget-boolean v0, p0, ${navClass.type}->pikoUsePikoIcon:Z
                if-eqz v0, :piko_keep_gear
                invoke-static {}, Lapp/morphe/extension/newx/settings/PikoSettingsIcon;->getDrawableId()I
                move-result v0
                if-eqz v0, :piko_keep_gear
                new-instance v1, Lcom/x/icons/b;
                invoke-direct {v1, v0}, Lcom/x/icons/b;-><init>(I)V
                return-object v1
                :piko_keep_gear
                sget-object v0, ${resolvedGearIconRef.definingClass}->${resolvedGearIconRef.name}:${resolvedGearIconRef.type}
                return-object v0
            """,
        )
        iconHelperMethod.removeInstruction(iconHelperMethod.implementation!!.instructions.size - 1)
        drawerClass.methods.add(iconHelperMethod)

        val iconReg = (navMethod.getInstruction(gearSgetIndex) as OneRegisterInstruction).registerA
        navMethod.addInstructions(
            gearSgetIndex + 1,
            """
                invoke-static/range {p0 .. p0}, ${drawerClass.type}->pikoGetDrawerIcon(${navClass.type})Lcom/x/icons/b;
                move-result-object v$iconReg
            """,
        )

        // 7. Dynamically find the drawer footer Row wrapping moonMethod, switch to Arrangement.SpaceBetween, and set 16dp horizontal padding
        classDefForEach { cls ->
            if (cls.type.startsWith("Lcom/x/main/drawer/")) {
                for (m in cls.methods) {
                    val mInsns = m.implementation?.instructions?.toList() ?: continue
                    val callsMoon = mInsns.any { insn ->
                        val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                        ref != null && ref.definingClass == drawerClass.type && ref.name == method.name
                    }
                    if (!callsMoon) continue
                    val arrIdx = mInsns.indexOfFirst { insn ->
                        insn.opcode == Opcode.SGET_OBJECT &&
                            ((insn as ReferenceInstruction).reference as? FieldReference)?.let { fRef ->
                                fRef.definingClass.startsWith("Landroidx/compose/foundation/layout/") &&
                                    classDefByOrNull(fRef.definingClass)?.staticFields?.count { it.type != fRef.type }?.let { it >= 6 } == true
                            } == true
                    }
                    val padIdx = mInsns.indexOfFirst { insn ->
                        insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                            ((insn as ReferenceInstruction).reference as? MethodReference)?.let { mRef ->
                                mRef.definingClass.startsWith("Landroidx/compose/foundation/layout/") &&
                                    mRef.returnType == "Landroidx/compose/ui/Modifier;" &&
                                    mRef.parameterTypes.map { it.toString() } == listOf(
                                        "Landroidx/compose/ui/Modifier;", "F", "F", "F", "F", "I",
                                    )
                            } == true
                    }
                    if (arrIdx == -1 && padIdx == -1) continue

                    val mutableFooterCls = mutableClassDefBy(cls)
                    val mutableFooterMethod = mutableFooterCls.methods.first {
                        it.name == m.name && it.parameters.map { p -> p.type } == m.parameters.map { p -> p.type }
                    }

                    // Resolve Arrangement.SpaceBetween dynamically (3rd field of the 4-field HorizontalOrVertical group)
                    var spaceBetweenRef: FieldReference? = null
                    if (arrIdx != -1) {
                        val arrFieldRef = (mInsns[arrIdx] as ReferenceInstruction).reference as FieldReference
                        val arrClass = classDefByOrNull(arrFieldRef.definingClass)
                        val hovFields = arrClass?.staticFields
                            ?.groupBy { it.type }
                            ?.values
                            ?.firstOrNull { it.size == 4 }
                        if (hovFields != null && hovFields.size >= 3) {
                            spaceBetweenRef = hovFields[2]
                        }
                    }

                    // Apply patches from highest index to lowest so indices stay valid
                    val ops = mutableListOf<Pair<Int, () -> Unit>>()
                    if (arrIdx != -1 && spaceBetweenRef != null) {
                        val sb = spaceBetweenRef
                        ops.add(arrIdx to {
                            val arrReg = (mutableFooterMethod.getInstruction(arrIdx) as OneRegisterInstruction).registerA
                            mutableFooterMethod.addInstructions(
                                arrIdx + 1,
                                "sget-object v$arrReg, ${sb.definingClass}->${sb.name}:${sb.type}",
                            )
                        })
                    }
                    if (padIdx != -1) {
                        ops.add(padIdx to {
                            val padCall = mutableFooterMethod.getInstruction(padIdx) as RegisterRangeInstruction
                            val startPadReg = padCall.startRegister + 1
                            val endPadReg = padCall.startRegister + 3
                            mutableFooterMethod.addInstructions(
                                padIdx,
                                """
                                    const/high16 v$startPadReg, 0x41800000
                                    const/high16 v$endPadReg, 0x41c00000
                                """,
                            )
                        })
                    }
                    ops.sortedByDescending { it.first }.forEach { it.second() }
                }
            }
        }

        // 8. Hide the duplicate "Piko Settings" text row across ALL drawer row composables dynamically
        val rowGuardMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoShouldSkipDrawerRow",
                listOf(ImmutableMethodParameter("Ljava/lang/String;", null, null)),
                "Z",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    3,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ),
        )
        rowGuardMethod.addInstructions(
            0,
            """
                invoke-static {}, ${drawerClass.type}->pikoIsDrawerPikoIconEnabled()Z
                move-result v0
                if-nez v0, :piko_row_enabled
                const/4 v0, 0x0
                return v0
                :piko_row_enabled
                invoke-static {}, Lapp/morphe/extension/newx/settings/ComposeSettingsHook;->getSettingsTitle()Ljava/lang/String;
                move-result-object v0
                invoke-static {p0, v0}, Lkotlin/jvm/internal/Intrinsics;->areEqual(Ljava/lang/Object;Ljava/lang/Object;)Z
                move-result v0
                return v0
            """,
        )
        rowGuardMethod.removeInstruction(rowGuardMethod.implementation!!.instructions.size - 1)
        drawerClass.methods.add(rowGuardMethod)

        fun findStringParamReg(m: MutableMethod): Int? {
            var reg = if (AccessFlags.STATIC.isSet(m.accessFlags)) 0 else 1
            for (param in m.parameters) {
                if (param.type == "Ljava/lang/String;") return reg
                reg += if (param.type == "J" || param.type == "D") 2 else 1
            }
            return null
        }

        val drawerRowTargets = mutableListOf<Pair<ClassDef, Pair<String, List<String>>>>()
        classDefForEach { cls ->
            if (cls.type.startsWith("Lcom/x/main/drawer/")) {
                for (m in cls.methods) {
                    if (m.returnType == "V" && AccessFlags.STATIC.isSet(m.accessFlags)) {
                        val pTypes = m.parameters.map { it.type }
                        if ("Ljava/lang/String;" in pTypes &&
                            "Lkotlin/jvm/functions/Function0;" in pTypes &&
                            "Landroidx/compose/ui/Modifier;" in pTypes &&
                            "Landroidx/compose/runtime/Composer;" in pTypes &&
                            pTypes.any { it.startsWith("Lcom/x/main/drawer/") }
                        ) {
                            drawerRowTargets.add(cls to (m.name to pTypes))
                        }
                    }
                }
            }
        }
        for ((cls, sig) in drawerRowTargets) {
            val mutCls = mutableClassDefBy(cls)
            val targetMethod = mutCls.methods.firstOrNull {
                it.name == sig.first && it.parameters.map { p -> p.type } == sig.second
            } ?: continue
            val strReg = findStringParamReg(targetMethod) ?: continue
            val impl = targetMethod.implementation ?: continue
            val paramRegs = targetMethod.parameters.sumOf { if (it.type == "J" || it.type == "D") 2 else 1 }
            if (impl.registerCount - paramRegs < 1) continue
            targetMethod.addInstructions(
                0,
                """
                    invoke-static/range {p$strReg .. p$strReg}, ${drawerClass.type}->pikoShouldSkipDrawerRow(Ljava/lang/String;)Z
                    move-result v0
                    if-eqz v0, :piko_show_row
                    return-void
                    :piko_show_row
                    nop
                """,
            )
        }

        val enabledMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoIsDrawerPikoIconEnabled",
                emptyList(),
                "Z",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    2,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ),
        )
        enabledMethod.addInstructions(
            0,
            """
                const-string v0, "newx.my_patches.drawer_piko_icon"
                const/4 v1, 0x1
                invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                move-result v0
                return v0
            """,
        )
        enabledMethod.removeInstruction(enabledMethod.implementation!!.instructions.size - 1)
        drawerClass.methods.add(enabledMethod)
    }

    finalize {
        classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
            val mutableReg = mutableClassDefBy(regDef)
            if (mutableReg.methods.none { it.name == "pikoRegisterDrawerPikoIconSettings" }) {
                val regMethod = ImmutableMethod(
                    SETTINGS_REGISTRY,
                    "pikoRegisterDrawerPikoIconSettings",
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
                    const-string v1, "newx.my_patches.drawer_piko_icon"
                    const-string v2, "piko_my_patches_drawer_piko_icon_title"
                    const-string v3, "piko_my_patches_drawer_piko_icon_summary"
                    const/16 v4, 0x46
                    invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                    const-string v0, "newx.my_patches.drawer_piko_icon"
                    const/4 v1, 0x1
                    const/4 v2, 0x1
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
                        "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterDrawerPikoIconSettings()V",
                    )
                }
            }
        }
    }
}
