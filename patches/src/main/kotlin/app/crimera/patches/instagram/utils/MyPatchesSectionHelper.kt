package app.crimera.patches.instagram.utils

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

internal const val SCREEN_BUILDER_CLASS = "Lapp/morphe/extension/instagram/settings/preference/ScreenBuilder;"
internal const val BOOLEAN_SETTING_CLASS = "Lapp/morphe/extension/instagram/settings/BooleanSetting;"
internal const val BASE_BOOLEAN_SETTING_CLASS = "Lapp/morphe/extension/crimera/settings/BooleanSetting;"
internal const val RESTART_POLICY_CLASS = "Lapp/morphe/extension/instagram/settings/RestartPolicy;"
internal const val SHARED_PREF_CLASS = "Lapp/morphe/extension/crimera/sharedPreference/SharedPref;"
internal const val UTILS_CLASS = "Lapp/morphe/extension/shared/Utils;"
private const val PIKO_FRAGMENT_MY_PATCHES = "piko_frag_my_patches"

internal fun addInstagramBooleanSettingHelpers(
    targetClass: MutableClass,
    fieldName: String,
    getterName: String,
    enabledName: String,
    prefKey: String,
    defaultValue: Boolean = true,
    restartRequired: Boolean = false,
) {
    val ownerType = targetClass.type
    val publicStatic = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
    val defaultBoolField = if (defaultValue) "TRUE" else "FALSE"
    val defaultInt = if (defaultValue) "0x1" else "0x0"
    val restartEnum = if (restartRequired) "REQUIRED" else "NOT_REQUIRED"

    targetClass.staticFields.add(
        ImmutableField(
            ownerType,
            fieldName,
            BOOLEAN_SETTING_CLASS,
            publicStatic,
            null,
            null,
            null,
        ).toMutable(),
    )

    val getterMethod =
        ImmutableMethod(
            ownerType,
            getterName,
            emptyList(),
            BOOLEAN_SETTING_CLASS,
            publicStatic,
            null,
            null,
            ImmutableMethodImplementation(
                4,
                listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                null,
                null,
            ),
        ).toMutable()

    getterMethod.addInstructions(
        0,
        """
        sget-object v0, $ownerType->$fieldName:$BOOLEAN_SETTING_CLASS
        if-nez v0, :piko_cached
        new-instance v0, $BOOLEAN_SETTING_CLASS
        const-string v1, "$prefKey"
        sget-object v2, Ljava/lang/Boolean;->$defaultBoolField:Ljava/lang/Boolean;
        sget-object v3, $RESTART_POLICY_CLASS->$restartEnum:$RESTART_POLICY_CLASS
        invoke-direct {v0, v1, v2, v3}, $BOOLEAN_SETTING_CLASS-><init>(Ljava/lang/String;Ljava/lang/Boolean;$RESTART_POLICY_CLASS)V
        sput-object v0, $ownerType->$fieldName:$BOOLEAN_SETTING_CLASS
        :piko_cached
        return-object v0
        """.trimIndent(),
    )
    getterMethod.removeInstruction(getterMethod.implementation!!.instructions.size - 1)
    targetClass.methods.add(getterMethod)

    val enabledMethod =
        ImmutableMethod(
            ownerType,
            enabledName,
            emptyList(),
            "Z",
            publicStatic,
            null,
            null,
            ImmutableMethodImplementation(
                1,
                listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                null,
                null,
            ),
        ).toMutable()

    enabledMethod.addInstructions(
        0,
        """
        invoke-static {}, $UTILS_CLASS->getContext()Landroid/content/Context;
        move-result-object v0
        if-nez v0, :piko_ctx_ok
        const/4 v0, $defaultInt
        return v0
        :piko_ctx_ok
        invoke-static {}, $ownerType->$getterName()$BOOLEAN_SETTING_CLASS
        move-result-object v0
        invoke-static {v0}, $SHARED_PREF_CLASS->getBooleanPref($BASE_BOOLEAN_SETTING_CLASS)Ljava/lang/Boolean;
        move-result-object v0
        if-nez v0, :piko_val_ok
        const/4 v0, $defaultInt
        return v0
        :piko_val_ok
        invoke-virtual {v0}, Ljava/lang/Boolean;->booleanValue()Z
        move-result v0
        return v0
        """.trimIndent(),
    )
    enabledMethod.removeInstruction(enabledMethod.implementation!!.instructions.size - 1)
    targetClass.methods.add(enabledMethod)
}

internal fun BytecodePatchContext.registerMyPatchesToggle(
    helperMethodName: String,
    title: String,
    description: String,
    settingOwnerType: String,
    settingGetterName: String,
) {
    val screenBuilderDef = classDefByOrNull(SCREEN_BUILDER_CLASS) ?: return
    val screenBuilder = mutableClassDefBy(screenBuilderDef)

    if (screenBuilder.methods.none { it.name == "pikoBuildMyPatchesSection" }) {
        val helperField = screenBuilder.fields.firstOrNull { it.name == "helper" } ?: return
        val helperType = helperField.type
        val catRetType =
            classDefByOrNull(helperType)?.methods?.firstOrNull {
                it.name == "categoryPreference" && it.parameters.size == 3
            }?.returnType ?: "Landroid/preference/Preference;"

        val addCategoryMethod =
            ImmutableMethod(
                SCREEN_BUILDER_CLASS,
                "pikoAddMyPatchesCategory",
                emptyList(),
                "V",
                AccessFlags.PRIVATE.value,
                null,
                null,
                ImmutableMethodImplementation(
                    5,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ).toMutable()

        addCategoryMethod.addInstructions(
            0,
            """
            iget-object v0, p0, $SCREEN_BUILDER_CLASS->helper:$helperType
            const-string v1, "My Patches"
            const-string v2, ""
            const-string v3, "$PIKO_FRAGMENT_MY_PATCHES"
            invoke-virtual {v0, v1, v2, v3}, $helperType->categoryPreference(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)$catRetType
            move-result-object v0
            iget-object v1, p0, $SCREEN_BUILDER_CLASS->screen:Landroid/preference/PreferenceScreen;
            invoke-virtual {v1, v0}, Landroid/preference/PreferenceScreen;->addPreference(Landroid/preference/Preference;)Z
            return-void
            """.trimIndent(),
        )
        addCategoryMethod.removeInstruction(addCategoryMethod.implementation!!.instructions.size - 1)
        screenBuilder.methods.add(addCategoryMethod)

        val sectionMethod =
            ImmutableMethod(
                SCREEN_BUILDER_CLASS,
                "pikoBuildMyPatchesSection",
                emptyList(),
                "V",
                AccessFlags.PUBLIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    1,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ).toMutable()
        screenBuilder.methods.add(sectionMethod)

        val normalizeIconKeyMethod =
            ImmutableMethod(
                SCREEN_BUILDER_CLASS,
                "pikoNormalizeIconKey",
                listOf(ImmutableMethodParameter("Ljava/lang/String;", null, null)),
                "Ljava/lang/String;",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    2,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ).toMutable()
        normalizeIconKeyMethod.addInstructions(
            0,
            """
            const-string v0, "$PIKO_FRAGMENT_MY_PATCHES"
            invoke-virtual {v0, p0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :piko_keep_key
            const-string p0, "piko_frag_dev_options"
            :piko_keep_key
            return-object p0
            """.trimIndent(),
        )
        normalizeIconKeyMethod.removeInstruction(normalizeIconKeyMethod.implementation!!.instructions.size - 1)
        screenBuilder.methods.add(normalizeIconKeyMethod)

        screenBuilder.methods.firstOrNull {
            (it.name == "buildHomeScreen" || it.name == "buildSettingsPage") && it.parameters.isEmpty()
        }?.addInstructions(
            0,
            """
            invoke-direct {p0}, $SCREEN_BUILDER_CLASS->pikoAddMyPatchesCategory()V
            """.trimIndent(),
        )

        (screenBuilder.methods.firstOrNull { it.name == "buildFragment" && it.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;" } ?: screenBuilder.methods.firstOrNull { m -> m.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;" && m.implementation?.instructions?.any { insn -> ((insn as? ReferenceInstruction)?.reference as? MethodReference)?.name == "buildSettingsPage" } == true } ?: throw PatchException("Could not find ScreenBuilder.buildFragment")).addInstructions(
            0,
            """
            const-string v0, "$PIKO_FRAGMENT_MY_PATCHES"
            invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :piko_not_my_patches
            invoke-virtual {p0}, $SCREEN_BUILDER_CLASS->pikoBuildMyPatchesSection()V
            return-void
            :piko_not_my_patches
nop
            """.trimIndent(),
        )

            listOf(
                "Lapp/morphe/extension/instagram/settings/preference/widgets/ButtonPref;",
                "Lapp/morphe/extension/instagram/settings/preference/SettingsCategory;",
            ).forEach { iconClass ->
                classDefByOrNull(iconClass)?.let { iconClassDef ->
                    mutableClassDefBy(iconClassDef).methods.firstOrNull {
                        it.name == "iconResourceNameForKey" &&
                            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
                            it.returnType == "Ljava/lang/String;"
                    }?.addInstructions(
                        0,
                        """
                       invoke-static {p0}, $SCREEN_BUILDER_CLASS->pikoNormalizeIconKey(Ljava/lang/String;)Ljava/lang/String;
move-result-object p0
                        """.trimIndent(),
                    )
                }
            }

            classDefByOrNull("Lapp/morphe/extension/instagram/settings/preference/fragments/FragmentHook;")?.let { fragmentHookDef ->
                val startFragment = mutableClassDefBy(fragmentHookDef).methods.firstOrNull {
                    it.name == "startFragment" &&
                        it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
                        it.returnType == "V"
                }
                val startActivityRef = startFragment?.implementation?.instructions
                    ?.filterIsInstance<ReferenceInstruction>()
                    ?.mapNotNull { it.reference as? MethodReference }
                    ?.firstOrNull { it.name == "startPikoActivity" }
                if (startFragment != null && startActivityRef != null) {
                    startFragment.addInstructions(
                        0,
                        """
                        const-string v0, "$PIKO_FRAGMENT_MY_PATCHES"
                        invoke-virtual {v0, p0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
                        move-result v0
                        if-eqz v0, :piko_other_frag
                        const-string v0, "My Patches"
                        invoke-static {p0, v0}, ${startActivityRef.definingClass}->startPikoActivity(Ljava/lang/String;Ljava/lang/String;)V
                        return-void
                        :piko_other_frag
nop
                        """.trimIndent(),
                    )
                }
            }
    }

        val helperType = screenBuilder.fields.firstOrNull { it.name == "helper" }?.type
        val switchPrefMethod = helperType?.let {
            classDefByOrNull(it)?.methods?.firstOrNull { m ->
                m.name == "switchPreference" && m.parameters.size == 3
            }
        }
        val regCount = if (switchPrefMethod != null) 5 else 4
    if (screenBuilder.methods.none { it.name == helperMethodName }) {
        val addToggleMethod =
            ImmutableMethod(
                SCREEN_BUILDER_CLASS,
                helperMethodName,
                emptyList(),
                "V",
                AccessFlags.PUBLIC.value,
                null,
                null,
                ImmutableMethodImplementation(
                    regCount,
                    listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)),
                    null,
                    null,
                ),
            ).toMutable()

        if (switchPrefMethod != null) {
            val switchRetType = switchPrefMethod.returnType
            val switchSettingParam = switchPrefMethod.parameters[2].type
            addToggleMethod.addInstructions(
                0,
                """
                iget-object v0, p0, $SCREEN_BUILDER_CLASS->helper:$helperType
                const-string v1, "$title"
                const-string v2, "$description"
                invoke-static {}, $settingOwnerType->$settingGetterName()$BOOLEAN_SETTING_CLASS
                move-result-object v3
                invoke-virtual {v0, v1, v2, v3}, $helperType->switchPreference(Ljava/lang/String;Ljava/lang/String;$switchSettingParam)$switchRetType
                move-result-object v0
                iget-object v1, p0, $SCREEN_BUILDER_CLASS->screen:Landroid/preference/PreferenceScreen;
                invoke-virtual {v1, v0}, Landroid/preference/PreferenceScreen;->addPreference(Landroid/preference/Preference;)Z
                return-void
                """.trimIndent(),
            )
        } else {
        addToggleMethod.addInstructions(
            0,
            """
            const-string v0, "$title"
            const-string v1, "$description"
            invoke-static {}, $settingOwnerType->$settingGetterName()$BOOLEAN_SETTING_CLASS
            move-result-object v2
            invoke-direct {p0, v0, v1, v2}, $SCREEN_BUILDER_CLASS->addLockableSwitch(Ljava/lang/String;Ljava/lang/String;$BOOLEAN_SETTING_CLASS)V
            return-void
            """.trimIndent(),
        )
        }
        addToggleMethod.removeInstruction(addToggleMethod.implementation!!.instructions.size - 1)
        screenBuilder.methods.add(addToggleMethod)

        val sectionMethod = screenBuilder.methods.first { it.name == "pikoBuildMyPatchesSection" }
        val insns = sectionMethod.implementation!!.instructions.toList()
        val lastReturnIdx = insns.indexOfLast { it.opcode == Opcode.RETURN_VOID }
        if (lastReturnIdx >= 0) {
            sectionMethod.addInstructions(
                lastReturnIdx,
                """
                invoke-virtual {p0}, $SCREEN_BUILDER_CLASS->$helperMethodName()V
                """.trimIndent(),
            )
        }
    }
}
