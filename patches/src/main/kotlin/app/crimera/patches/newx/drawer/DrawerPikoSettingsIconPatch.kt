package app.crimera.patches.newx.drawer

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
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

internal val drawerIconButtonFingerprint = Fingerprint(
    definingClass = "Lcom/x/main/drawer/a0;",
    name = "a",
    returnType = "V",
    parameters = listOf(
        "I",
        "Landroidx/compose/runtime/Composer;",
        "Landroidx/compose/ui/Modifier;",
        "Lkotlin/jvm/functions/Function0;",
    ),
)

internal val navbarIconLambdaFingerprint = Fingerprint(
    definingClass = "Lcom/x/compose/navbars/a;",
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
    ),
)

@Suppress("unused")
val drawerPikoSettingsIconPatch = bytecodePatch(
    name = "Drawer Piko settings icon",
    description = "Moves Piko Settings from the drawer footer list to a bottom-right Piko gear icon with balanced left/right margins, keeping Explore's normal gear icon untouched.",
) {
    compatibleWith(COMPATIBILITY_NEW_X)
    dependsOn(drawerPikoSettingsIconResourcesPatch)

    execute {
        val drawerClass = drawerIconButtonFingerprint.classDef
        val method = drawerIconButtonFingerprint.method

        // 1. In drawer/a->g, replace Arrangement.Start (n->a) with Arrangement.SpaceBetween (n->g)
       val initialB0Index = method.implementation!!.instructions.indexOfFirst { insn -> insn.opcode == Opcode.INVOKE_STATIC_RANGE && ((insn as ReferenceInstruction).reference as? MethodReference)?.let { it.definingClass == "Landroidx/compose/material3/b0;" && it.name == "h" } == true }
       val arrangementIndex = if (initialB0Index != -1) method.implementation!!.instructions.take(initialB0Index).indexOfLast { insn -> insn.opcode == Opcode.SGET_OBJECT && (insn as ReferenceInstruction).reference.toString().contains("Landroidx/compose/foundation/layout/n;->a:") } else -1
        if (arrangementIndex != -1) {
            val arrReg = (method.getInstruction(arrangementIndex) as OneRegisterInstruction).registerA
            method.addInstructions(
                arrangementIndex + 1,
                """
                    sget-object v$arrReg, Landroidx/compose/foundation/layout/n;->g:Landroidx/compose/foundation/layout/a3;
                """,
            )
        }

        // 1b. Tag field on navbars/a so ONLY our drawer instance uses the Piko P-gear icon (Explore keeps normal o-gear)
        val navClass = navbarIconLambdaFingerprint.classDef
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

        // 2. Helper method to render the second IconButton inside the same Row using tagged navbars/a(4, false)
        val helperMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoDrawerGear",
                listOf(
                    ImmutableMethodParameter("Landroidx/compose/runtime/Composer;", null, null),
                ),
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
                new-instance v0, Lcom/x/compose/navbars/a;
                const/4 v1, 0x0
const/4 v2, 0x4
                invoke-direct {v0, v1, v2}, Lcom/x/compose/navbars/a;-><init>(ZB)V
                const/4 v1, 0x1
                iput-boolean v1, v0, Lcom/x/compose/navbars/a;->pikoUsePikoIcon:Z
                const v1, 0x6704e102
                invoke-static {v1, v0, p0}, Landroidx/compose/runtime/internal/i;->e(ILkotlin/Function;Landroidx/compose/runtime/Composer;)Landroidx/compose/runtime/internal/h;
                move-result-object v5
                invoke-static {}, Lapp/morphe/extension/newx/settings/ComposeSettingsHook;->getSettingsClickHandler()Lkotlin/jvm/functions/Function0;
                move-result-object v0
                if-eqz v0, :piko_skip
                sget-object v1, Landroidx/compose/ui/q;->a:Landroidx/compose/ui/q;
                const/4 v2, 0x0
                const/4 v3, 0x0
                const/4 v4, 0x0
                move-object v6, p0
                const/high16 v7, 0x180000
                const/16 v8, 0x3c
                invoke-static/range {v0 .. v8}, Landroidx/compose/material3/b0;->h(Lkotlin/jvm/functions/Function0;Landroidx/compose/ui/Modifier;ZLandroidx/compose/material3/p5;Landroidx/compose/ui/graphics/h1;Lkotlin/jvm/functions/Function2;Landroidx/compose/runtime/Composer;II)V
                :piko_skip
                nop
            """,
        )
        drawerClass.methods.add(helperMethod)

        // 3. Call pikoDrawerGear(v8) right after the theme toggle IconButton (b0.h) inside the Row (branchless)
        val b0Index = method.implementation!!.instructions.indexOfFirst { insn ->
            insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                ((insn as ReferenceInstruction).reference as MethodReference).let {
                    it.definingClass == "Landroidx/compose/material3/b0;" && it.name == "h"
                }
        }
        if (b0Index == -1) error("Could not find Material3 IconButton (b0.h) in drawer/a->g")

        val composerReg = (method.getInstruction(b0Index) as RegisterRangeInstruction).startRegister + 6
                method.addInstructions(
            b0Index + 1,
            """
                invoke-static/range {v$composerReg .. v$composerReg}, ${drawerClass.type}->pikoDrawerGear(Landroidx/compose/runtime/Composer;)V
            """,
        )

        // 4. Helper method to resolve Piko Settings icon ONLY when navbars/a.pikoUsePikoIcon == true
        val iconHelperMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoGetDrawerIcon",
                listOf(
                    ImmutableMethodParameter("Lcom/x/compose/navbars/a;", null, null),
                ),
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
                iget-boolean v0, p0, Lcom/x/compose/navbars/a;->pikoUsePikoIcon:Z
                if-eqz v0, :piko_keep_ca
                invoke-static {}, Lapp/morphe/extension/newx/settings/PikoSettingsIcon;->getDrawableId()I
                move-result v0
                if-eqz v0, :piko_keep_ca
                new-instance v1, Lcom/x/icons/b;
                invoke-direct {v1, v0}, Lcom/x/icons/b;-><init>(I)V
                return-object v1
                :piko_keep_ca
               sget-object v0, Lcom/x/icons/a;->Ja:Lcom/x/icons/b;
               return-object v0
            """,
        )
        iconHelperMethod.removeInstruction(iconHelperMethod.implementation!!.instructions.size - 1)
        drawerClass.methods.add(iconHelperMethod)

        val navMethod = navbarIconLambdaFingerprint.method
        val caIndex = navMethod.implementation!!.instructions.indexOfFirst { insn ->
            insn.opcode == Opcode.SGET_OBJECT &&
                (insn as ReferenceInstruction).reference.toString().contains("Lcom/x/icons/a;->Ja:")
        }
        if (caIndex != -1) {
            val iconReg = (navMethod.getInstruction(caIndex) as OneRegisterInstruction).registerA
            navMethod.addInstructions(
                caIndex + 1,
                """
                    invoke-static/range {p0 .. p0}, ${drawerClass.type}->pikoGetDrawerIcon(Lcom/x/compose/navbars/a;)Lcom/x/icons/b;
                    move-result-object v$iconReg
                """,
            )
        }

        // 5. Hide the "Piko Settings" text row by hooking index 0 of drawer/a->u
        val rowGuardMethod = MutableMethod(
            ImmutableMethod(
                drawerClass.type,
                "pikoShouldSkipDrawerRow",
                listOf(
                    ImmutableMethodParameter("Ljava/lang/String;", null, null),
                ),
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

       val mClass = classDefByOrNull("Lcom/x/main/drawer/m;")?.let { mutableClassDefBy(it) }
        val mFooterMethod = mClass?.methods?.firstOrNull {
            it.name == "e" &&
                it.returnType == "V" &&
                it.parameters.map { p -> p.type } == listOf(
                    "I",
                    "Landroidx/compose/runtime/Composer;",
                    "Landroidx/compose/ui/Modifier;",
                    "Lkotlin/jvm/functions/Function0;",
                )
        }
        if (mFooterMethod != null) {
            val footerInsns = mFooterMethod.implementation!!.instructions
            val footerArrIndex = footerInsns.indexOfFirst { insn ->
                insn.opcode == Opcode.SGET_OBJECT &&
                    (insn as ReferenceInstruction).reference.toString().contains("Landroidx/compose/foundation/layout/n;->a:")
            }
            val footerPadIndex = footerInsns.indexOfFirst { insn ->
                insn.opcode == Opcode.INVOKE_STATIC_RANGE &&
                    ((insn as ReferenceInstruction).reference as? MethodReference)?.let {
                        it.definingClass == "Landroidx/compose/foundation/layout/c;" && it.name == "K"
                    } == true
            }
            if (footerArrIndex != -1) {
                val arrReg = (mFooterMethod.getInstruction(footerArrIndex) as OneRegisterInstruction).registerA
                mFooterMethod.addInstructions(
                    footerArrIndex + 1,
                    """
                        sget-object v$arrReg, Landroidx/compose/foundation/layout/n;->g:Landroidx/compose/foundation/layout/a3;
                    """,
                )
            }
            if (footerPadIndex != -1) {
                val padCall = mFooterMethod.getInstruction(footerPadIndex) as RegisterRangeInstruction
                val startPadReg = padCall.startRegister + 1
                val endPadReg = padCall.startRegister + 3
                mFooterMethod.addInstructions(
                    footerPadIndex,
                    """
                        const/high16 v$startPadReg, 0x41800000
                        const/high16 v$endPadReg, 0x41800000
                    """,
                )
            }
        }
val oMethod = mClass?.methods?.firstOrNull { it.name == "o" && it.returnType == "V" && it.parameters.any { p -> p.type == "Ljava/lang/String;" } }
         if (oMethod != null) {
            val oStrReg = findStringParamReg(oMethod)
            if (oStrReg != null) {
                oMethod.addInstructions(
                    0,
                    """
                        invoke-static/range {p$oStrReg .. p$oStrReg}, ${drawerClass.type}->pikoShouldSkipDrawerRow(Ljava/lang/String;)Z
                        move-result v0
                        if-eqz v0, :piko_show_row
                        return-void
                        :piko_show_row
                        nop
                    """,
                )
            }
         }       
        val dMethod = drawerClass.methods.firstOrNull { it.name == "d" && it.returnType == "V" && it.parameters.any { p -> p.type == "Ljava/lang/String;" } }
        
         if (dMethod != null) {
            val dStrReg = findStringParamReg(dMethod)
            if (dStrReg != null) {
                dMethod.addInstructions(
                    0,
                    """
                        invoke-static/range {p$dStrReg .. p$dStrReg}, ${drawerClass.type}->pikoShouldSkipDrawerRow(Ljava/lang/String;)Z
                        move-result v0
                        if-eqz v0, :piko_show_row
                        return-void
                        :piko_show_row
                        nop
                    """,
                )
            }
         }
       val enabledMethod = MutableMethod(
            ImmutableMethod(
                "${drawerClass.type}",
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
      
