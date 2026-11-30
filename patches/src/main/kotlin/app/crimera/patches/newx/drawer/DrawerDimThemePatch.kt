package app.crimera.patches.newx.drawer

import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import org.w3c.dom.Element

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val SETTING_CLASS = "Lapp/morphe/extension/shared/settings/Setting;"
private const val UTILS_CLASS = "Lapp/morphe/extension/shared/Utils;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val drawerDimThemeResourcesPatch = resourcePatch {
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
            addStringIfMissing("piko_my_patches_drawer_dim_theme_title", "Drawer Dim theme")
            addStringIfMissing(
                "piko_my_patches_drawer_dim_theme_summary",
                "Show Dim theme option in the side drawer Dark mode sheet",
            )
        }
    }
}

@Suppress("unused")
val drawerDimThemePatch = bytecodePatch(
    name = "Drawer Dim theme",
    description = "Adds Crimera's Dim theme option to the Dark mode sheet opened from the side drawer moon button.",
) {
    compatibleWith(COMPATIBILITY_NEW_X)
    dependsOn(drawerDimThemeResourcesPatch)

    execute {
        // 1. Dynamically locate DarkMode enum in com/x/android/theme/api/ (has OFF, ON, AUTO)
        var darkModeEnum: String? = null
        classDefForEach { cls ->
            if (darkModeEnum == null && cls.type.startsWith("Lcom/x/android/theme/api/")) {
                val names = cls.staticFields.map { it.name }.toSet()
                if ("OFF" in names && "ON" in names && "AUTO" in names) {
                    darkModeEnum = cls.type
                }
            }
        }
        val resolvedDarkModeEnum = darkModeEnum ?: "Lcom/x/android/theme/api/f;"

        // 2. Dynamically locate the Dark mode sheet composable & its radio row method
        var themeUiDef: ClassDef? = null
        var sheetMethodName: String? = null
        var radioMethodRef: MethodReference? = null

        fun isRadioRowCall(ref: MethodReference): Boolean =
            ref.definingClass.startsWith("Lcom/x/ui/common/ports/preference/") &&
                ref.returnType == "V" &&
                ref.parameterTypes.size == 10 &&
                ref.parameterTypes[0].toString() == "Ljava/lang/String;" &&
                ref.parameterTypes[1].toString() == "Landroidx/compose/ui/Modifier;" &&
                ref.parameterTypes[4].toString() == "Z" &&
                ref.parameterTypes[6].toString() == "Lkotlin/jvm/functions/Function0;" &&
                ref.parameterTypes[7].toString() == "Landroidx/compose/runtime/Composer;"

        classDefForEach { cls ->
            if (themeUiDef == null && cls.type.startsWith("Lcom/x/android/theme/impl/ui/")) {
                for (m in cls.methods) {
                    if (m.parameters.size == 5 &&
                        m.parameters[0].type == resolvedDarkModeEnum &&
                        m.parameters[1].type == "Lkotlin/jvm/functions/Function1;" &&
                        m.parameters[2].type == "Landroidx/compose/ui/Modifier;" &&
                        m.parameters[3].type == "Landroidx/compose/runtime/Composer;"
                    ) {
                        val insns = m.implementation?.instructions ?: continue
                        val radioCalls = insns.mapNotNull { insn ->
                            val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                            if (ref != null && isRadioRowCall(ref)) ref else null
                        }
                        if (radioCalls.size >= 3) {
                            themeUiDef = cls
                            sheetMethodName = m.name
                            radioMethodRef = radioCalls.first()
                            break
                        }
                    }
                }
            }
        }

        val resolvedThemeUiDef = themeUiDef
            ?: throw PatchException("DrawerDimThemePatch: could not find Dark mode sheet UI class")
        val resolvedRadioRef = radioMethodRef
            ?: throw PatchException("DrawerDimThemePatch: could not find radio row composable")
        val themeUiClass = resolvedThemeUiDef.type
        val mutableThemeUi = mutableClassDefBy(resolvedThemeUiDef)

        val sheetMethod = mutableThemeUi.methods.first {
            it.name == sheetMethodName && it.parameters.size == 5 && it.parameters[0].type == resolvedDarkModeEnum
        }
        val insns = sheetMethod.implementation!!.instructions.toList()
        val radioCallIndices = insns.mapIndexedNotNull { idx, insn ->
            val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
            if (ref != null && ref.definingClass == resolvedRadioRef.definingClass && ref.name == resolvedRadioRef.name) idx else null
        }
        if (radioCallIndices.size < 3) {
            throw PatchException("DrawerDimThemePatch: expected >=3 radio rows in Dark mode sheet")
        }

        // 3. Dynamically extract the click lambda class & its ON case byte from the 2nd radio row
        var clickLambdaClass: String? = null
        val onCaseBytes = mutableSetOf<Int>()
        for (i in radioCallIndices[1] - 1 downTo radioCallIndices[0]) {
            val insn = insns[i]
            if (insn.opcode == Opcode.INVOKE_DIRECT) {
                val ref = (insn as ReferenceInstruction).reference as? MethodReference ?: continue
                if (ref.name == "<init>" &&
                    ref.parameterTypes.size == 2 &&
                    ref.parameterTypes[0].toString() == "Lkotlin/jvm/functions/Function1;" &&
                    ref.parameterTypes[1].toString() == "B"
                ) {
                    clickLambdaClass = ref.definingClass
                    val byteReg = (insn as FiveRegisterInstruction).registerE
                    for (j in i - 1 downTo maxOf(0, i - 8)) {
                        val prev = insns[j]
                        if (prev is OneRegisterInstruction && prev.registerA == byteReg && prev is NarrowLiteralInstruction) {
                            onCaseBytes.add(prev.narrowLiteral)
                            break
                        }
                    }
                    break
                }
            }
        }
        val resolvedClickLambdaClass = clickLambdaClass
            ?: throw PatchException("DrawerDimThemePatch: could not find click lambda class")

        // Also scan any other method in themeUiClass that constructs clickLambdaClass for an ON radio row
        for (m in mutableThemeUi.methods) {
            val mInsns = m.implementation?.instructions?.toList() ?: continue
            val mRadioIndices = mInsns.mapIndexedNotNull { idx, insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                if (ref != null && ref.definingClass == resolvedRadioRef.definingClass && ref.name == resolvedRadioRef.name) idx else null
            }
            if (mRadioIndices.size >= 2) {
                for (i in mRadioIndices[1] - 1 downTo mRadioIndices[0]) {
                    val insn = mInsns[i]
                    if (insn.opcode == Opcode.INVOKE_DIRECT) {
                        val ref = (insn as ReferenceInstruction).reference as? MethodReference ?: continue
                        if (ref.definingClass == resolvedClickLambdaClass && ref.name == "<init>" && ref.parameterTypes.size == 2) {
                            val byteReg = (insn as FiveRegisterInstruction).registerE
                            for (j in i - 1 downTo maxOf(0, i - 8)) {
                                val prev = mInsns[j]
                                if (prev is OneRegisterInstruction && prev.registerA == byteReg && prev is NarrowLiteralInstruction) {
                                    onCaseBytes.add(prev.narrowLiteral)
                                    break
                                }
                            }
                            break
                        }
                    }
                }
            }
        }
        if (onCaseBytes.isEmpty()) {
            onCaseBytes.addAll(listOf(0x2, 0x4))
        }

        val clickDef = classDefByOrNull(resolvedClickLambdaClass)
            ?: throw PatchException("DrawerDimThemePatch: click lambda class $resolvedClickLambdaClass not found")
        val byteFieldName = clickDef.instanceFields.first { it.type == "B" }.name
        val fnFieldName = clickDef.instanceFields.first { it.type == "Lkotlin/jvm/functions/Function1;" }.name
        val radioParamSig = resolvedRadioRef.parameterTypes.joinToString("")

        fun addStaticHelper(
            name: String,
            params: List<String>,
            returnType: String,
            registerCount: Int,
            smali: String,
        ) {
            val impl = MutableMethodImplementation(registerCount)
            impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
            val helper = ImmutableMethod(
                themeUiClass,
                name,
                params.map { ImmutableMethodParameter(it, null, null) },
                returnType,
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                impl,
            ).toMutable()
            helper.addInstructions(0, smali)
            helper.removeInstruction(helper.implementation!!.instructions.size - 1)
            mutableThemeUi.methods.add(helper)
        }

        addStaticHelper(
            name = "pikoIsDrawerDimEnabled",
            params = emptyList(),
            returnType = "Z",
            registerCount = 2,
            smali = """
                const-string v0, "newx.my_patches.drawer_dim_theme"
                const/4 v1, 0x1
                invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                move-result v0
                return v0
            """.trimIndent(),
        )

        addStaticHelper(
            name = "pikoIsDimTheme",
            params = emptyList(),
            returnType = "Z",
            registerCount = 2,
            smali = """
                const-string v0, "newx.theme.dark_style"
                const-string v1, "contrast"
                invoke-static {v0, v1}, $SETTINGS_REGISTRY->getStringOrDefault(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
                move-result-object v0
                const-string v1, "dim"
                invoke-virtual {v1, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
                move-result v0
                return v0
            """.trimIndent(),
        )

        addStaticHelper(
            name = "pikoIsLightsOutSelected",
            params = listOf("Z"),
            returnType = "Z",
            registerCount = 2,
            smali = """
                invoke-static {}, $themeUiClass->pikoIsDrawerDimEnabled()Z
                move-result v0
                if-nez v0, :piko_lights_out_enabled
                return p0
                :piko_lights_out_enabled
                if-eqz p0, :ret_false
                invoke-static {}, $themeUiClass->pikoIsDimTheme()Z
                move-result v0
                if-nez v0, :ret_false
                const/4 v0, 0x1
                return v0
                :ret_false
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
        )

        addStaticHelper(
            name = "pikoRestartApp",
            params = emptyList(),
            returnType = "V",
            registerCount = 3,
            smali = """
                const-wide/16 v0, 0xc8
                invoke-static {v0, v1}, Ljava/lang/Thread;->sleep(J)V
                invoke-static {}, $UTILS_CLASS->getContext()Landroid/content/Context;
                move-result-object v0
                if-eqz v0, :exit
                invoke-virtual {v0}, Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;
                move-result-object v1
                invoke-virtual {v0}, Landroid/content/Context;->getPackageName()Ljava/lang/String;
                move-result-object v2
                invoke-virtual {v1, v2}, Landroid/content/pm/PackageManager;->getLaunchIntentForPackage(Ljava/lang/String;)Landroid/content/Intent;
                move-result-object v1
                if-eqz v1, :exit
                const v2, 0x10008000
                invoke-virtual {v1, v2}, Landroid/content/Intent;->addFlags(I)Landroid/content/Intent;
                invoke-virtual {v0, v1}, Landroid/content/Context;->startActivity(Landroid/content/Intent;)V
                invoke-static {}, Ljava/lang/Runtime;->getRuntime()Ljava/lang/Runtime;
                move-result-object v0
                const/4 v1, 0x0
                invoke-virtual {v0, v1}, Ljava/lang/Runtime;->exit(I)V
                :exit
                return-void
            """.trimIndent(),
        )

        addStaticHelper(
            name = "pikoRenderDimRow",
            params = listOf(resolvedDarkModeEnum, "Lkotlin/jvm/functions/Function1;", "Landroidx/compose/ui/Modifier;", "Landroidx/compose/runtime/Composer;"),
            returnType = "V",
            registerCount = 14,
            smali = """
                invoke-static {}, $themeUiClass->pikoIsDrawerDimEnabled()Z
                move-result v0
                if-nez v0, :piko_dim_row_enabled
                return-void
                :piko_dim_row_enabled
                const-string v0, "Dim"
                const/4 v1, 0x0
                const/4 v2, 0x0
                const/4 v3, 0x0
                sget-object v5, $resolvedDarkModeEnum->ON:$resolvedDarkModeEnum
                if-ne p0, v5, :not_sel
                invoke-static {}, $themeUiClass->pikoIsDimTheme()Z
                move-result v4
                goto :build_row
                :not_sel
                const/4 v4, 0x0
                :build_row
                const/4 v5, 0x0
                new-instance v6, $resolvedClickLambdaClass
                const/16 v7, 0x63
                invoke-direct {v6, p1, v7}, $resolvedClickLambdaClass-><init>(Lkotlin/jvm/functions/Function1;B)V
                move-object/from16 v7, p3
                const/4 v8, 0x0
                const/16 v9, 0x2e
                invoke-static/range {v0 .. v9}, ${resolvedRadioRef.definingClass}->${resolvedRadioRef.name}($radioParamSig)V
                return-void
            """.trimIndent(),
        )

        // Insert Dim row right after the 3rd radio row ("Use device settings")
        sheetMethod.addInstructions(
            radioCallIndices[2] + 1,
            "invoke-static/range {p0 .. p3}, $themeUiClass->pikoRenderDimRow(${resolvedDarkModeEnum}Lkotlin/jvm/functions/Function1;Landroidx/compose/ui/Modifier;Landroidx/compose/runtime/Composer;)V",
        )
        // Adjust "On" row (2nd radio row) selected state dynamically
        val selectedReg = (insns[radioCallIndices[1]] as? RegisterRangeInstruction)?.startRegister?.plus(4)
        if (selectedReg != null) {
            sheetMethod.addInstructions(
                radioCallIndices[1],
                """
                    invoke-static/range {v$selectedReg .. v$selectedReg}, $themeUiClass->pikoIsLightsOutSelected(Z)Z
                    move-result v$selectedReg
                """.trimIndent(),
            )
        }

        // Hook click lambda invoke() for Dim (case 0x63) and dynamically discovered ON case bytes
        val onChecksSmali = buildString {
            for (b in onCaseBytes) {
                appendLine("const/16 v1, 0x${b.toString(16)}")
                appendLine("if-eq v0, v1, :piko_on_matched")
            }
            appendLine("goto :piko_orig")
        }.trimEnd()

        val mutableClick = mutableClassDefBy(clickDef)
        mutableClick.methods.firstOrNull { it.name == "invoke" && it.parameters.isEmpty() }?.addInstructions(
            0,
            """
                iget-byte v0, p0, $resolvedClickLambdaClass->$byteFieldName:B
                const/16 v1, 0x63
                if-ne v0, v1, :piko_check_on
                invoke-static {}, $themeUiClass->pikoIsDimTheme()Z
                move-result v0
                const-string v1, "newx.theme.dark_style"
                const-string v2, "dim"
                invoke-static {v1, v2}, $SETTINGS_REGISTRY->pikoSetString(Ljava/lang/String;Ljava/lang/String;)V
                iget-object v1, p0, $resolvedClickLambdaClass->$fnFieldName:Lkotlin/jvm/functions/Function1;
                sget-object v2, $resolvedDarkModeEnum->ON:$resolvedDarkModeEnum
                invoke-interface {v1, v2}, Lkotlin/jvm/functions/Function1;->invoke(Ljava/lang/Object;)Ljava/lang/Object;
                if-nez v0, :piko_dim_done
                invoke-static {}, $themeUiClass->pikoRestartApp()V
                :piko_dim_done
                sget-object v0, Lkotlin/Unit;->a:Lkotlin/Unit;
                return-object v0
                :piko_check_on
                $onChecksSmali
                :piko_on_matched
                invoke-static {}, $themeUiClass->pikoIsDimTheme()Z
                move-result v0
                if-eqz v0, :piko_orig
                const-string v1, "newx.theme.dark_style"
                const-string v2, "default"
                invoke-static {v1, v2}, $SETTINGS_REGISTRY->pikoSetString(Ljava/lang/String;Ljava/lang/String;)V
                iget-object v1, p0, $resolvedClickLambdaClass->$fnFieldName:Lkotlin/jvm/functions/Function1;
                sget-object v2, $resolvedDarkModeEnum->ON:$resolvedDarkModeEnum
                invoke-interface {v1, v2}, Lkotlin/jvm/functions/Function1;->invoke(Ljava/lang/Object;)Ljava/lang/Object;
                invoke-static {}, $themeUiClass->pikoRestartApp()V
                sget-object v0, Lkotlin/Unit;->a:Lkotlin/Unit;
                return-object v0
                :piko_orig
                nop
            """.trimIndent(),
        )
    }

    finalize {
        classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
            val mutableReg = mutableClassDefBy(regDef)
            if (mutableReg.methods.none { it.name == "pikoSetString" }) {
                val impl = MutableMethodImplementation(3)
                impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
                val setter = ImmutableMethod(
                    SETTINGS_REGISTRY,
                    "pikoSetString",
                    listOf(
                        ImmutableMethodParameter("Ljava/lang/String;", null, null),
                        ImmutableMethodParameter("Ljava/lang/String;", null, null),
                    ),
                    "V",
                    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                    null,
                    null,
                    impl,
                ).toMutable()
                setter.addInstructions(
                    0,
                    """
                        invoke-static {p0}, $SETTINGS_REGISTRY->findSetting(Ljava/lang/String;)$SETTING_CLASS
                        move-result-object v0
                        if-eqz v0, :done
                        invoke-virtual {v0, p1}, $SETTING_CLASS->save(Ljava/lang/Object;)V
                        :done
                        return-void
                    """.trimIndent(),
                )
                setter.removeInstruction(setter.implementation!!.instructions.size - 1)
                mutableReg.methods.add(setter)
            }
            if (mutableReg.methods.none { it.name == "pikoRegisterDrawerDimSettings" }) {
                val regMethod = ImmutableMethod(
                    SETTINGS_REGISTRY,
                    "pikoRegisterDrawerDimSettings",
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
                    const-string v1, "newx.my_patches.drawer_dim_theme"
                    const-string v2, "piko_my_patches_drawer_dim_theme_title"
                    const-string v3, "piko_my_patches_drawer_dim_theme_summary"
                    const/16 v4, 0x3c
                    invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                    const-string v0, "newx.my_patches.drawer_dim_theme"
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
                        "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterDrawerDimSettings()V",
                    )
                }
            }
        }
    }
}
