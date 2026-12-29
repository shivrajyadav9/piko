package app.crimera.patches.newx.home.gear

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.PackedSwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import org.w3c.dom.Element

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val homeTimelineGearResourcesPatch = resourcePatch {
    execute {
        document("res/values/strings.xml").use { doc ->
            val resources = doc.getElementsByTagName("resources").item(0)
            val existingNodes = doc.getElementsByTagName("string")
            val existingNames = HashSet<String>(existingNodes.length)
            for (i in 0 until existingNodes.length) {
                val el = existingNodes.item(i) as? Element ?: continue
                existingNames.add(el.getAttribute("name"))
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
            addStringIfMissing("piko_my_patches_home_timeline_gear_title", "Home timeline gear button")
            addStringIfMissing(
                "piko_my_patches_home_timeline_gear_summary",
                "Show the custom timelines gear icon in the top-right of the Home bar",
            )
        }
    }
}

@Suppress("unused")
val homeTimelineGearPatch = bytecodePatch(
    name = "Home timeline gear button",
    description = "Places a 25dp gear icon in the top-right corner of the Home bar (in place of the Premium upsell) that opens the custom timelines picker.",
) {
    dependsOn(homeTimelineGearResourcesPatch)
    compatibleWith(COMPATIBILITY_NEW_X)

    execute {
        fun hasStringInToString(cls: ClassDef, needle: String, exact: Boolean = false): Boolean =
            cls.methods.any { m ->
                m.name == "toString" && m.implementation?.instructions?.any { insn ->
                    insn.opcode == Opcode.CONST_STRING &&
                        ((insn as ReferenceInstruction).reference as? StringReference)?.string?.let { str -> if (exact) str == needle else str.contains(needle) } == true
                } == true
            }

        // 1. Dynamically locate HomeTabbedState (toString contains "HomeTabbedState(features=")
        var hostClassDef: ClassDef? = null
        classDefForEach { cls ->
            if (hostClassDef == null && cls.type.startsWith("Lcom/x/home/") && hasStringInToString(cls, "HomeTabbedState(features=")) {
                hostClassDef = cls
            }
        }
        val resolvedHostDef = hostClassDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find HomeTabbedState class")
        val hostClass = mutableClassDefBy(resolvedHostDef)
        val hostType = hostClass.type

        val initMethod = hostClass.methods.firstOrNull {
            it.name == "<init>" && it.parameters.size == 5 && it.parameters[3].type == "Z" && it.parameters[4].type == "Z"
        } ?: throw PatchException("HomeTimelineGearPatch: could not find HomeTabbedState <init>")
        val navStateType = initMethod.parameters[2].type

        // 2. Dynamically locate Follow nav button singleton (implements navStateType, toString == "Follow")
        var followClassDef: ClassDef? = null
        classDefForEach { cls ->
            if (followClassDef == null &&
                cls.type.startsWith("Lcom/x/home/") &&
                navStateType in cls.interfaces &&
                hasStringInToString(cls, "Follow", exact = true)
            ) {
                followClassDef = cls
            }
        }
        val resolvedFollowDef = followClassDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find Follow nav state singleton")
        val followField = resolvedFollowDef.staticFields.first { it.type == resolvedFollowDef.type }

        // 3. Dynamically locate OnHomeNavButtonClicked & OnAddTabButtonClicked singletons
        var onHomeNavDef: ClassDef? = null
        classDefForEach { cls ->
            if (onHomeNavDef == null && cls.type.startsWith("Lcom/x/home/") && hasStringInToString(cls, "OnHomeNavButtonClicked", exact = true)) {
                onHomeNavDef = cls
            }
        }
        val resolvedOnHomeNavDef = onHomeNavDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find OnHomeNavButtonClicked")
        val onHomeNavField = resolvedOnHomeNavDef.staticFields.first { it.type == resolvedOnHomeNavDef.type }
        val homeEventType = resolvedOnHomeNavDef.interfaces.first()

        var onAddTabDef: ClassDef? = null
        classDefForEach { cls ->
            if (onAddTabDef == null &&
                cls.type.startsWith("Lcom/x/home/") &&
                homeEventType in cls.interfaces &&
                hasStringInToString(cls, "OnAddTabButtonClicked", exact = true)
            ) {
                onAddTabDef = cls
            }
        }
        val resolvedOnAddTabDef = onAddTabDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find OnAddTabButtonClicked")
        val onAddTabField = resolvedOnAddTabDef.staticFields.first { it.type == resolvedOnAddTabDef.type }

        // 4. Dynamically locate Gear icon field from navbars/a (same badge-dot anchor as DrawerPikoSettingsIconPatch)
        var gearIconRef: FieldReference? = null
        classDefForEach { cls ->
            if (gearIconRef == null &&
                   cls.type.startsWith("Lcom/x/") &&
                   cls.methods.any { it.name == "<init>" && it.parameters.size == 2 && it.parameters[0].type == "Z" && it.parameters[1].type == "B" }
               ) { 
                val inv = cls.methods.firstOrNull { it.name == "invoke" && it.parameters.size == 2 } ?: return@classDefForEach
                val invInsns = inv.implementation?.instructions?.toList() ?: return@classDefForEach
                for (i in invInsns.indices) {
                    val insn = invInsns[i]
                    if (insn.opcode == Opcode.SGET_OBJECT) {
                        val fRef = (insn as ReferenceInstruction).reference as? FieldReference ?: continue
                        if (fRef.type == "Lcom/x/icons/b;" && fRef.definingClass.startsWith("Lcom/x/icons/")) {
                            // require IF_EQZ right after icon draw
                        val hasRotate90 = (maxOf(0, i - 25) until i).any { k ->
                            val prev = invInsns[k]
                            prev is NarrowLiteralInstruction && prev.narrowLiteral == 0x42b40000
                        }
                        if (hasRotate90) continue
                            for (j in i + 1 until minOf(invInsns.size - 1, i + 12)) {
                                val next = invInsns[j]
                                if (next.opcode == Opcode.INVOKE_STATIC_RANGE) {
                                    val mRef = (next as ReferenceInstruction).reference as? MethodReference
                                    if (mRef != null && mRef.parameterTypes.firstOrNull()?.toString() == "Lcom/x/icons/b;") {
                                        if (invInsns[j + 1].opcode == Opcode.IF_EQZ) { gearIconRef = fRef }; break
                                    }
                                } 
                            }
                        }
                    }
                    if (gearIconRef != null) break
                }
            }
        }
        val resolvedGearIconRef = gearIconRef
            ?: throw PatchException("HomeTimelineGearPatch: could not find Gear icon field")

        // 5. Dynamically locate Modifier.Companion and Modifier.size(Dp)
        var modifierCompanionRef: FieldReference? = null
        classDefForEach { cls ->
            if (modifierCompanionRef == null &&
                cls.type.startsWith("Landroidx/compose/ui/") &&
                "Landroidx/compose/ui/Modifier;" in cls.interfaces
            ) {
                val sf = cls.staticFields.firstOrNull { it.type == cls.type }
                if (sf != null) modifierCompanionRef = sf
            }
        }
        val resolvedModifierComp = modifierCompanionRef
            ?: throw PatchException("HomeTimelineGearPatch: could not find Modifier.Companion")

        var sizeMethodRef: MethodReference? = null
        classDefForEach { cls ->
            if (sizeMethodRef == null && cls.type.startsWith("Landroidx/compose/foundation/layout/")) {
                for (m in cls.methods) {
                    if (AccessFlags.STATIC.isSet(m.accessFlags) &&
                        m.returnType == "Landroidx/compose/ui/Modifier;" &&
                        m.parameters.map { it.type } == listOf("Landroidx/compose/ui/Modifier;", "F")
                    ) {
                        val mInsns = m.implementation?.instructions ?: continue
                        val creates4FloatSizeElement = mInsns.any { insn ->
                            (insn.opcode == Opcode.INVOKE_DIRECT || insn.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
                                ((insn as ReferenceInstruction).reference as? MethodReference)?.let { ref ->
                                    ref.name == "<init>" &&
                                ref.parameterTypes.map { it.toString() } == listOf("F", "F", "F", "F", "Z")
                                } == true
                        }
                        val hasNaN = mInsns.any { insn ->
                            insn is NarrowLiteralInstruction && insn.narrowLiteral == 0x7fc00000
                        }
                        if (creates4FloatSizeElement && !hasNaN) {
                            sizeMethodRef = m
                            break
                        }
                    }
                }
            }
        }
        val resolvedSizeRef = sizeMethodRef
            ?: throw PatchException("HomeTimelineGearPatch: could not find Modifier.size(Dp)")

      // 6. Dynamically locate the Follow icon composable lambda & its switch case byte
        var iconClassDef: ClassDef? = null
        var iconCaseByte: Int? = null
        classDefForEach { cls ->
            if (iconClassDef == null) {
                for (m in cls.methods) {
                    if (m.returnType == "V" &&
                        m.parameters.map { it.type } == listOf(
                            navStateType,
                            "Lkotlin/jvm/functions/Function0;",
                            "Landroidx/compose/ui/Modifier;",
                            "Landroidx/compose/runtime/Composer;",
                            "I",
                        )
                    ) {
                        val mInsns = m.implementation?.instructions?.toList() ?: continue
                        val followIdx = mInsns.indexOfFirst { insn ->
                            insn.opcode == Opcode.SGET_OBJECT &&
                                ((insn as ReferenceInstruction).reference as? FieldReference)?.let {
                                    it.definingClass == resolvedFollowDef.type && it.name == followField.name
                                } == true
                        }
                        if (followIdx == -1) continue
                        val sgetRel = mInsns.drop(followIdx + 1).take(35).indexOfFirst { insn ->
                            insn.opcode == Opcode.SGET_OBJECT &&
                                ((insn as ReferenceInstruction).reference as? FieldReference)?.type?.startsWith("Landroidx/compose/runtime/internal/") == true
                        }
                        if (sgetRel == -1) continue
                        val sgetIdx = followIdx + 1 + sgetRel
                        val lambdaFieldRef = (mInsns[sgetIdx] as ReferenceInstruction).reference as FieldReference

                        for (k in (sgetIdx + 1)..minOf(mInsns.size - 1, sgetIdx + 20)) {
                            val mi = mInsns[k]
                            if (mi.opcode == Opcode.INVOKE_DIRECT) {
                                val ref = (mi as ReferenceInstruction).reference as? MethodReference ?: continue
                                if (ref.name == "<init>" && !ref.definingClass.startsWith("Landroidx/compose/runtime/internal/")) {
                                    iconClassDef = classDefByOrNull(ref.definingClass)
                                    if (ref.parameterTypes.size == 1 && ref.parameterTypes[0].toString() == "B") {
                                        val byteReg = (mi as FiveRegisterInstruction).registerD
                                        for (j in k - 1 downTo maxOf(0, k - 8)) {
                                            val prev = mInsns[j]
                                            if (prev is OneRegisterInstruction && prev.registerA == byteReg && prev is NarrowLiteralInstruction) {
                                                iconCaseByte = prev.narrowLiteral
                                                break
                                            }
                                        }
                                    }
                                    break
                                }
                            }
                        }

                        if (iconClassDef == null) {

                        val holderDef = classDefByOrNull(lambdaFieldRef.definingClass) ?: continue
                        val clinit = holderDef.methods.firstOrNull { it.name == "<clinit>" } ?: continue
                        val cInsns = clinit.implementation?.instructions?.toList() ?: continue
                        val sputIdx = cInsns.indexOfFirst { insn ->
                            insn.opcode == Opcode.SPUT_OBJECT &&
                                ((insn as ReferenceInstruction).reference as? FieldReference)?.let {
                                    it.definingClass == lambdaFieldRef.definingClass && it.name == lambdaFieldRef.name
                                } == true
                        }
                        if (sputIdx == -1) continue
                        for (k in sputIdx - 1 downTo maxOf(0, sputIdx - 15)) {
                            val ci = cInsns[k]
                            if (ci.opcode == Opcode.INVOKE_DIRECT) {
                                val ref = (ci as ReferenceInstruction).reference as? MethodReference ?: continue
                                if (ref.name == "<init>" && !ref.definingClass.startsWith("Landroidx/compose/runtime/internal/")) {
                                    iconClassDef = classDefByOrNull(ref.definingClass)
                                    if (ref.parameterTypes.size == 1 && ref.parameterTypes[0].toString() == "B") {
                                        val byteReg = (ci as FiveRegisterInstruction).registerD
                                        for (j in k - 1 downTo maxOf(0, k - 8)) {
                                            val prev = cInsns[j]
                                            if (prev is OneRegisterInstruction && prev.registerA == byteReg && prev is NarrowLiteralInstruction) {
                                                iconCaseByte = prev.narrowLiteral
                                                break
                                            }
                                        }
                                    }
                                    break
                                }
                            }
                        }
                        }
                        if (iconClassDef != null) break
                    }
                }
            }
        }
        val resolvedIconClassDef = iconClassDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find home nav icon composable")

        // 7. Dynamically locate the click lambda (in com/x/home/, invoke() referencing OnHomeNavButtonClicked)
        var clickClassDef: ClassDef? = null
        classDefForEach { cls ->
            if (clickClassDef == null) {
                val inv = cls.methods.firstOrNull {
                    it.name == "invoke" && it.returnType == "Ljava/lang/Object;" && it.parameters.isEmpty()
                } ?: return@classDefForEach
                val hasClickRef = inv.implementation?.instructions?.any { insn ->
                    insn.opcode == Opcode.SGET_OBJECT &&
                        ((insn as ReferenceInstruction).reference as? FieldReference)?.let { fRef ->
                            fRef.definingClass == resolvedOnHomeNavDef.type && fRef.name == onHomeNavField.name
                        } == true
                } == true
                if (hasClickRef) clickClassDef = cls
            }
        }
        val resolvedClickClassDef = clickClassDef
            ?: throw PatchException("HomeTimelineGearPatch: could not find OnHomeNavButtonClicked click lambda")

        // 8. Add helper methods on hostClass
        val enabledMethod = ImmutableMethod(
            hostType,
            "pikoIsHomeGearEnabled",
            emptyList(),
            "Z",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    const-string v0, "newx.my_patches.home_timeline_gear"
                    const/4 v1, 0x1
                    invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                    move-result v0
                    return v0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(enabledMethod)

        val filterNavStateMethod = ImmutableMethod(
            hostType,
            "pikoFilterNavState",
            listOf(ImmutableMethodParameter(navStateType, null, null)),
            navStateType,
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $hostType->pikoIsHomeGearEnabled()Z
                    move-result v0
                    if-eqz v0, :piko_keep_state
                    sget-object p0, ${followField.definingClass}->${followField.name}:${followField.type}
                    :piko_keep_state
                    return-object p0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(filterNavStateMethod)

        val filterNavIconMethod = ImmutableMethod(
            hostType,
            "pikoFilterNavIcon",
            listOf(ImmutableMethodParameter("Lcom/x/icons/b;", null, null)),
            "Lcom/x/icons/b;",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $hostType->pikoIsHomeGearEnabled()Z
                    move-result v0
                    if-eqz v0, :piko_keep
                    sget-object v0, ${resolvedGearIconRef.definingClass}->${resolvedGearIconRef.name}:${resolvedGearIconRef.type}
                    return-object v0
                    :piko_keep
                    return-object p0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(filterNavIconMethod)

        val filterGearModifierMethod = ImmutableMethod(
            hostType,
            "pikoFilterGearModifier",
            listOf(ImmutableMethodParameter("Landroidx/compose/ui/Modifier;", null, null)),
            "Landroidx/compose/ui/Modifier;",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(3, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $hostType->pikoIsHomeGearEnabled()Z
                    move-result v0
                    if-eqz v0, :piko_keep
                    sget-object v0, ${resolvedModifierComp.definingClass}->${resolvedModifierComp.name}:${resolvedModifierComp.type}
                    const/high16 v1, 0x41c80000
                    invoke-static {v0, v1}, ${resolvedSizeRef.definingClass}->${resolvedSizeRef.name}(Landroidx/compose/ui/Modifier;F)Landroidx/compose/ui/Modifier;
                    move-result-object v0
                    return-object v0
                    :piko_keep
                    return-object p0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(filterGearModifierMethod)

        val filterGearMaskMethod = ImmutableMethod(
            hostType,
            "pikoFilterGearMask",
            listOf(ImmutableMethodParameter("I", null, null)),
            "I",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $hostType->pikoIsHomeGearEnabled()Z
                    move-result v0
                    if-eqz v0, :piko_keep
                    const/16 v0, 0x18
                    return v0
                    :piko_keep
                    return p0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(filterGearMaskMethod)

        val filterNavClickMethod = ImmutableMethod(
            hostType,
            "pikoFilterNavClick",
            listOf(ImmutableMethodParameter(homeEventType, null, null)),
            homeEventType,
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static {}, $hostType->pikoIsHomeGearEnabled()Z
                    move-result v0
                    if-eqz v0, :piko_keep
                    sget-object v0, ${onAddTabField.definingClass}->${onAddTabField.name}:${onAddTabField.type}
                    return-object v0
                    :piko_keep
                    return-object p0
                """.trimIndent(),
            )
            removeInstruction(implementation!!.instructions.size - 1)
        }
        hostClass.methods.add(filterNavClickMethod)

        // 9. Hook HomeTabbedState.<init>
        initMethod.addInstructions(
            0,
            """
                invoke-static/range {p3 .. p3}, $hostType->pikoFilterNavState($navStateType)$navStateType
                move-result-object p3
            """,
        )

        // 10. Hook first icon draw in iconMethod (dynamically resolving registers from invoke-static/range)
        val iconClass = mutableClassDefBy(resolvedIconClassDef)
        val iconMethod = iconClass.methods.first {
            it.name == "invoke" && it.returnType == "Ljava/lang/Object;" && it.parameters.size == 2
        }
        val insns = iconMethod.implementation!!.instructions.toList()
       var caseStartIndex = 0
        if (iconCaseByte != null) {
            val insnOffsets = IntArray(insns.size)
            var off = 0
            for (i in insns.indices) {
                insnOffsets[i] = off
                off += insns[i].codeUnits
            }
            val switchIdx = insns.indexOfFirst { it.opcode == Opcode.PACKED_SWITCH }
            if (switchIdx != -1) {
                val switchOff = insnOffsets[switchIdx]
                val payloadOff = switchOff + (insns[switchIdx] as OffsetInstruction).codeOffset
                val payload = insns.indices.firstOrNull { insnOffsets[it] == payloadOff }
                    ?.let { insns[it] as? PackedSwitchPayload }
                val targetEl = payload?.switchElements?.firstOrNull { it.key == iconCaseByte }
                if (targetEl != null) {
                    val targetOff = switchOff + targetEl.offset
                    val targetIdx = insns.indices.firstOrNull { insnOffsets[it] == targetOff }
                    if (targetIdx != null) caseStartIndex = targetIdx
                }
            }
        }
        val firstIconSgetIndex = insns.indexOfFirstIndexed(caseStartIndex) { insn ->
            insn.opcode == Opcode.SGET_OBJECT &&
                ((insn as ReferenceInstruction).reference as? FieldReference)?.type == "Lcom/x/icons/b;"
        }
        if (firstIconSgetIndex == -1) throw PatchException("HomeTimelineGearPatch: could not find icon SGET_OBJECT")

        val jCallIndex = insns.indexOfFirstIndexed(firstIconSgetIndex) { insn ->
            insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                ((insn as ReferenceInstruction).reference as? MethodReference)?.let {
                    
                        it.parameterTypes.firstOrNull()?.toString() == "Lcom/x/icons/b;"
                } == true
        }
        if (jCallIndex == -1) throw PatchException("HomeTimelineGearPatch: could not find icon draw call")

        val jCall = insns[jCallIndex] as RegisterRangeInstruction
        val modifierReg = jCall.startRegister + 2
        val maskReg = jCall.startRegister + 8
        val iconReg = (insns[firstIconSgetIndex] as OneRegisterInstruction).registerA

        // Insert at higher index (jCallIndex) first so firstIconSgetIndex stays valid
        iconMethod.addInstructions(
            jCallIndex,
            """
                invoke-static/range {v$modifierReg .. v$modifierReg}, $hostType->pikoFilterGearModifier(Landroidx/compose/ui/Modifier;)Landroidx/compose/ui/Modifier;
                move-result-object v$modifierReg
                invoke-static/range {v$maskReg .. v$maskReg}, $hostType->pikoFilterGearMask(I)I
                move-result v$maskReg
            """,
        )
        iconMethod.addInstructions(
            firstIconSgetIndex + 1,
            """
                invoke-static/range {v$iconReg .. v$iconReg}, $hostType->pikoFilterNavIcon(Lcom/x/icons/b;)Lcom/x/icons/b;
                move-result-object v$iconReg
            """,
        )

        // 11. Hook clickMethod
        val clickClass = mutableClassDefBy(resolvedClickClassDef)
        val clickMethod = clickClass.methods.first {
            it.name == "invoke" && it.returnType == "Ljava/lang/Object;" && it.parameters.isEmpty()
        }
        val xIndex = clickMethod.implementation!!.instructions.indexOfFirst { insn ->
            insn.opcode == Opcode.SGET_OBJECT &&
                ((insn as ReferenceInstruction).reference as? FieldReference)?.let { fRef ->
                    fRef.definingClass == resolvedOnHomeNavDef.type && fRef.name == onHomeNavField.name
                } == true
        }
        if (xIndex == -1) throw PatchException("HomeTimelineGearPatch: could not find OnHomeNavButtonClicked SGET_OBJECT")
        val clickReg = (clickMethod.getInstruction(xIndex) as OneRegisterInstruction).registerA
        clickMethod.addInstructions(
            xIndex + 1,
            """
                invoke-static/range {v$clickReg .. v$clickReg}, $hostType->pikoFilterNavClick($homeEventType)$homeEventType
                move-result-object v$clickReg
            """,
        )
    }

    finalize {
        val regDef = classDefByOrNull(SETTINGS_REGISTRY) ?: return@finalize
        val mutableReg = mutableClassDefBy(regDef)
        if (mutableReg.methods.none { it.name == "pikoRegisterHomeGearSettings" }) {
            val registerSettingsMethod = ImmutableMethod(
                SETTINGS_REGISTRY,
                "pikoRegisterHomeGearSettings",
                emptyList(),
                "V",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(6, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
            ).toMutable().apply {
                addInstructions(
                    0,
                    """
                        const-string v0, "newx.my_patches"
                        const-string v1, "piko_my_patches_category_title"
                        const-string v2, "piko_my_patches_category_summary"
                        const-string v3, "ic_vector_wrench"
                        const/16 v4, 0x32
                        invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerCategory(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                        const-string v0, "newx.my_patches"
                        const-string v1, "newx.my_patches.home_timeline_gear"
                        const-string v2, "piko_my_patches_home_timeline_gear_title"
                        const-string v3, "piko_my_patches_home_timeline_gear_summary"
                        const/16 v4, 0x50
                        invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                        const-string v0, "newx.my_patches.home_timeline_gear"
                        const/4 v1, 0x1
                        const/4 v2, 0x1
                        invoke-static {v0, v1, v2}, $SETTINGS_REGISTRY->configureToggle(Ljava/lang/String;ZZ)V
                        return-void
                    """.trimIndent(),
                )
                removeInstruction(implementation!!.instructions.size - 1)
            }
            mutableReg.methods.add(registerSettingsMethod)
        }
        val builtInDef = classDefByOrNull(BUILT_IN_SETTINGS) ?: return@finalize
        val mutableBuiltIn = mutableClassDefBy(builtInDef)
        val registerAll = mutableBuiltIn.methods.firstOrNull { it.name == "register" && it.parameters.isEmpty() } ?: return@finalize
        val retIdx = registerAll.implementation!!.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        if (retIdx >= 0) {
            registerAll.addInstructions(
                retIdx,
                "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterHomeGearSettings()V",
            )
        }
    }
}

private inline fun <T> List<T>.indexOfFirstIndexed(startIndex: Int, predicate: (T) -> Boolean): Int {
    for (i in startIndex until size) {
        if (predicate(this[i])) return i
    }
    return -1
}
