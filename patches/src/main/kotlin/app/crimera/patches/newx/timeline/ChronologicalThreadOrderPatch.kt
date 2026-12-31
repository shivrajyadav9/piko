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
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x

private const val SETTINGS_REGISTRY = "Lapp/morphe/extension/crimera/settings/SettingsRegistry;"
private const val BUILT_IN_SETTINGS = "Lapp/morphe/extension/newx/settings/BuiltInSettings;"

private val chronologicalThreadOrderResourcesPatch =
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
                    "piko_my_patches_chronological_thread_order_title" to "Chronological thread order",
                    "piko_my_patches_chronological_thread_order_summary" to "Sort ancestor tweets above a clicked reply in chronological order",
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
val chronologicalThreadOrderPatch =
    bytecodePatch(
        name = "Chronological thread order",
        description = "Sorts ancestor posts above a clicked reply in chronological order with an on/off toggle inside My Patches in Piko Settings.",
    ) {
        compatibleWith(COMPATIBILITY_NEW_X)
        dependsOn(chronologicalThreadOrderResourcesPatch)

        execute {
            var postDetailClassDef: ClassDef? = null
            var focalIdGetter: Method? = null
            classDefForEach { cls ->
                if (postDetailClassDef == null) {
                    val getter = cls.methods.firstOrNull { m ->
                        m.parameters.isEmpty() &&
                            m.returnType.startsWith("Lcom/x/models/") &&
                            m.implementation?.instructions?.any { insn ->
                                insn.opcode == Opcode.CONST_STRING &&
                                    ((insn as ReferenceInstruction).reference as? StringReference)?.string ==
                                    "Focal post id read before the timeline exists"
                            } == true
                    }
                    if (getter != null) {
                        postDetailClassDef = cls
                        focalIdGetter = getter
                    }
                }
            }

            val postDetailCls = postDetailClassDef
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find PostDetail component class")
            val getter = focalIdGetter
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find focal post id getter")

            val postDetailType = postDetailCls.type
            val postIdType = getter.returnType

            val focalIdFieldName = getter.implementation!!.instructions
                .firstNotNullOfOrNull { insn ->
                    if (insn.opcode == Opcode.IGET_OBJECT) {
                        val ref = (insn as ReferenceInstruction).reference as? FieldReference
                        if (ref?.definingClass == postDetailType && ref.type == postIdType) ref.name else null
                    } else null
                } ?: throw PatchException("ChronologicalThreadOrderPatch: could not find focal post id field")

            val postIdClassDef = classDefByOrNull(postIdType)
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find post id class $postIdType")
            val postIdLongField = postIdClassDef.instanceFields.firstOrNull { it.type == "J" }?.name
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find long field on $postIdType")

            val mutablePostDetail = mutableClassDefBy(postDetailCls)
            val transformMethod = mutablePostDetail.methods.firstOrNull { m ->
                (m.accessFlags and AccessFlags.STATIC.value) == 0 &&
                    m.parameters.size == 1 &&
                    m.parameters[0].type == m.returnType &&
                    m.implementation?.instructions?.any { insn ->
                        (insn.opcode == Opcode.INVOKE_INTERFACE || insn.opcode == Opcode.INVOKE_VIRTUAL) &&
                            ((insn as ReferenceInstruction).reference as? MethodReference)?.let { ref ->
                                ref.name == "subList" && ref.parameterTypes == listOf("I", "I")
                            } == true
                    } == true
            } ?: throw PatchException("ChronologicalThreadOrderPatch: could not find timeline state transform method")

            val stateType = transformMethod.returnType
            val stateClassDef = classDefByOrNull(stateType)
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find state class $stateType")
            val itemsField = stateClassDef.instanceFields.firstOrNull {
                it.type.startsWith("Lkotlinx/collections/immutable/")
            } ?: throw PatchException("ChronologicalThreadOrderPatch: could not find immutable list field on $stateType")
            val itemsFieldName = itemsField.name
            val itemsFieldType = itemsField.type

            val insns = transformMethod.implementation!!.instructions.toList()
            val subListIdx = insns.indexOfFirst { insn ->
                (insn.opcode == Opcode.INVOKE_INTERFACE || insn.opcode == Opcode.INVOKE_VIRTUAL) &&
                    ((insn as ReferenceInstruction).reference as? MethodReference)?.let { ref ->
                        ref.name == "subList" && ref.parameterTypes == listOf("I", "I")
                    } == true
            }
            if (subListIdx < 0) {
                throw PatchException("ChronologicalThreadOrderPatch: subList call not found in transform method")
            }

            var postItemType: String? = null
            var postFieldName: String? = null
            var postFieldType: String? = null
            var getIdMethodRef: MethodReference? = null
            var getIdOpcode: String? = null

            for (i in 0 until subListIdx) {
                val insn = insns[i]
                if (postItemType == null && insn.opcode == Opcode.INSTANCE_OF) {
                    val t = ((insn as ReferenceInstruction).reference as? TypeReference)?.type
                    if (t != null && t.startsWith("Lcom/x/models/")) {
                        postItemType = t
                    }
                } else if (postItemType != null && postFieldName == null && insn.opcode == Opcode.IGET_OBJECT) {
                    val ref = (insn as ReferenceInstruction).reference as? FieldReference
                    if (ref?.definingClass == postItemType) {
                        postFieldName = ref.name
                        postFieldType = ref.type
                    }
                } else if (postFieldType != null && getIdMethodRef == null &&
                    (insn.opcode == Opcode.INVOKE_INTERFACE || insn.opcode == Opcode.INVOKE_VIRTUAL)
                ) {
                    val ref = (insn as ReferenceInstruction).reference as? MethodReference
                    if (ref?.definingClass == postFieldType && ref.parameterTypes.isEmpty() && ref.returnType == postIdType) {
                        getIdMethodRef = ref
                        getIdOpcode = if (insn.opcode == Opcode.INVOKE_INTERFACE) "invoke-interface" else "invoke-virtual"
                    }
                }
            }

            val resolvedPostItemType = postItemType
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find TimelinePostItem type")
            val resolvedPostFieldName = postFieldName
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find post field on $resolvedPostItemType")
            val resolvedPostFieldType = postFieldType
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find post field type")
            val resolvedGetIdRef = getIdMethodRef
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find getId() on $resolvedPostFieldType")
            val resolvedGetIdOpcode = getIdOpcode!!

            var toPersistentListRef: MethodReference? = null
            var copyStateRef: MethodReference? = null
            var copyStateIdx = -1

            for (i in (subListIdx + 1) until minOf(insns.size, subListIdx + 25)) {
                val insn = insns[i]
                if (insn.opcode == Opcode.INVOKE_STATIC || insn.opcode == Opcode.INVOKE_STATIC_RANGE) {
                    val ref = (insn as ReferenceInstruction).reference as? MethodReference ?: continue
                    if (toPersistentListRef == null &&
                        ref.parameterTypes.size == 1 &&
                        ref.parameterTypes[0] == "Ljava/lang/Iterable;" &&
                        ref.returnType.startsWith("Lkotlinx/collections/immutable/")
                    ) {
                        toPersistentListRef = ref
                    } else if (copyStateRef == null &&
                        ref.definingClass == stateType &&
                        ref.returnType == stateType &&
                        ref.parameterTypes.size == 5 &&
                        ref.parameterTypes[0] == stateType &&
                        ref.parameterTypes[1] == itemsFieldType &&
                        ref.parameterTypes[3] == "Z" &&
                        ref.parameterTypes[4] == "I"
                    ) {
                        copyStateRef = ref
                        copyStateIdx = i
                        break
                    }
                }
            }

            val resolvedToPersistent = toPersistentListRef
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find toPersistentList helper")
            val resolvedCopyState = copyStateRef
                ?: throw PatchException("ChronologicalThreadOrderPatch: could not find state copy method on $stateType")

            var copyMask = 0x1d
            for (i in (copyStateIdx - 1) downTo subListIdx) {
                val insn = insns[i]
                if (insn is NarrowLiteralInstruction) {
                    val lit = insn.narrowLiteral
                    if (lit in 1..63 && (lit and 2) == 0) {
                        copyMask = lit
                        break
                    }
                }
            }
            val copyMaskHex = "0x${copyMask.toString(16)}"
            val copyParams = resolvedCopyState.parameterTypes.joinToString("")

            val getPostIdHelper = ImmutableMethod(
                postDetailType,
                "pikoGetPostId",
                listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
                "J",
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(3, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
            ).toMutable()
            getPostIdHelper.addInstructions(
                0,
                """
                instance-of v0, p0, $resolvedPostItemType
                if-eqz v0, :not_post
                check-cast p0, $resolvedPostItemType
                iget-object v0, p0, $resolvedPostItemType->$resolvedPostFieldName:$resolvedPostFieldType
                if-eqz v0, :not_post
                $resolvedGetIdOpcode {v0}, ${resolvedGetIdRef.definingClass}->${resolvedGetIdRef.name}()$postIdType
                move-result-object v0
                if-eqz v0, :not_post
                iget-wide v0, v0, $postIdType->$postIdLongField:J
                return-wide v0
                :not_post
                const-wide/16 v0, -0x1
                return-wide v0
                """.trimIndent(),
            )
            getPostIdHelper.removeInstruction(getPostIdHelper.implementation!!.instructions.size - 1)
            mutablePostDetail.methods.add(getPostIdHelper)

            val sortHelper = ImmutableMethod(
                postDetailType,
                "pikoSortThreadChronologically",
                listOf(
                    ImmutableMethodParameter(postDetailType, null, null),
                    ImmutableMethodParameter(stateType, null, null),
                ),
                stateType,
                AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(16, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
            ).toMutable()
            sortHelper.addInstructions(
                0,
                """
                const-string v0, "newx.my_patches.chronological_thread_order"
                const/4 v1, 0x1
                invoke-static {v0, v1}, $SETTINGS_REGISTRY->getBooleanOrDefault(Ljava/lang/String;Z)Z
                move-result v0
                if-eqz v0, :ret_orig

                if-eqz p1, :ret_orig
                iget-object v12, p0, $postDetailType->$focalIdFieldName:$postIdType
                if-eqz v12, :ret_orig
                iget-wide v2, v12, $postIdType->$postIdLongField:J

                iget-object v6, p1, $stateType->$itemsFieldName:$itemsFieldType
                if-eqz v6, :ret_orig
                invoke-interface {v6}, Ljava/util/List;->size()I
                move-result v7
                const/4 v0, 0x3
                if-lt v7, v0, :ret_orig

                const/4 v8, 0x0
                :find_focal_loop
                if-ge v8, v7, :ret_orig
                invoke-interface {v6, v8}, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v12
                invoke-static {v12}, $postDetailType->pikoGetPostId(Ljava/lang/Object;)J
                move-result-wide v0
                cmp-long v12, v0, v2
                if-nez v12, :find_focal_next
                move v7, v8
                goto :focal_found
                :find_focal_next
                add-int/lit8 v8, v8, 0x1
                goto :find_focal_loop

                :focal_found
                const/4 v0, 0x2
                if-lt v7, v0, :ret_orig

                const/4 v8, 0x0
                const/4 v9, 0x0
                const/4 v10, 0x0
                const-wide/16 v4, 0x0
                :check_loop
                if-ge v8, v7, :check_done
                invoke-interface {v6, v8}, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v12
                invoke-static {v12}, $postDetailType->pikoGetPostId(Ljava/lang/Object;)J
                move-result-wide v0
                const-wide/16 v2, 0x0
                cmp-long v12, v0, v2
                if-lez v12, :check_next
                if-lez v9, :check_set_prev
                cmp-long v12, v0, v4
                if-gez v12, :check_set_prev
                const/4 v10, 0x1
                goto :check_done
                :check_set_prev
                move-wide v4, v0
                add-int/lit8 v9, v9, 0x1
                :check_next
                add-int/lit8 v8, v8, 0x1
                goto :check_loop

                :check_done
                if-eqz v10, :ret_orig

                new-instance v12, Ljava/util/ArrayList;
                invoke-direct {v12, v6}, Ljava/util/ArrayList;-><init>(Ljava/util/Collection;)V
                move-object v6, v12

                const/4 v8, 0x0
                :outer_loop
                if-ge v8, v7, :sort_done
                invoke-virtual {v6, v8}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;
                move-result-object v10
                invoke-static {v10}, $postDetailType->pikoGetPostId(Ljava/lang/Object;)J
                move-result-wide v0
                const-wide/16 v2, 0x0
                cmp-long v12, v0, v2
                if-lez v12, :outer_next

                add-int/lit8 v9, v8, 0x1
                :inner_loop
                if-ge v9, v7, :outer_next
                invoke-virtual {v6, v9}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;
                move-result-object v11
                invoke-static {v11}, $postDetailType->pikoGetPostId(Ljava/lang/Object;)J
                move-result-wide v4
                cmp-long v12, v4, v2
                if-lez v12, :inner_next
                cmp-long v12, v4, v0
                if-gez v12, :inner_next

                invoke-virtual {v6, v8, v11}, Ljava/util/ArrayList;->set(ILjava/lang/Object;)Ljava/lang/Object;
                invoke-virtual {v6, v9, v10}, Ljava/util/ArrayList;->set(ILjava/lang/Object;)Ljava/lang/Object;
                move-object v10, v11
                move-wide v0, v4

                :inner_next
                add-int/lit8 v9, v9, 0x1
                goto :inner_loop

                :outer_next
                add-int/lit8 v8, v8, 0x1
                goto :outer_loop

                :sort_done
                invoke-static {v6}, ${resolvedToPersistent.definingClass}->${resolvedToPersistent.name}(Ljava/lang/Iterable;)${resolvedToPersistent.returnType}
                move-result-object v1
                move-object v0, p1
                const/4 v2, 0x0
                const/4 v3, 0x0
                const/16 v4, $copyMaskHex
                invoke-static/range {v0 .. v4}, $stateType->${resolvedCopyState.name}($copyParams)$stateType
                move-result-object v0
                return-object v0

                :ret_orig
                return-object p1
                """.trimIndent(),
            )
            sortHelper.removeInstruction(sortHelper.implementation!!.instructions.size - 1)
            mutablePostDetail.methods.add(sortHelper)

            transformMethod.addInstructions(
                0,
                """
                invoke-static/range {p0 .. p1}, $postDetailType->pikoSortThreadChronologically($postDetailType$stateType)$stateType
                move-result-object p1
                """.trimIndent(),
            )
        }

        finalize {
            classDefByOrNull(SETTINGS_REGISTRY)?.let { regDef ->
                val mutableReg = mutableClassDefBy(regDef)
                if (mutableReg.methods.none { it.name == "pikoRegisterChronologicalThreadOrderSettings" }) {
                    val regMethod = ImmutableMethod(
                        SETTINGS_REGISTRY,
                        "pikoRegisterChronologicalThreadOrderSettings",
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
                            const-string v1, "newx.my_patches.chronological_thread_order"
                            const-string v2, "piko_my_patches_chronological_thread_order_title"
                            const-string v3, "piko_my_patches_chronological_thread_order_summary"
                            const/16 v4, 0x6e
                            invoke-static/range {v0 .. v4}, $SETTINGS_REGISTRY->registerToggle(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V
                            const-string v0, "newx.my_patches.chronological_thread_order"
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
                            "invoke-static {}, $SETTINGS_REGISTRY->pikoRegisterChronologicalThreadOrderSettings()V",
                        )
                    }
                }
            }
        }
    }
