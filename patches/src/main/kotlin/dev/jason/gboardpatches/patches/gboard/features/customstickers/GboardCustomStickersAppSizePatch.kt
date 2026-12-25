package dev.jason.gboardpatches.patches.gboard.features.customstickers

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesExtensionCarrierPatch
import dev.jason.gboardpatches.patches.gboard.shared.isMethodReference
import dev.jason.gboardpatches.patches.gboard.shared.isOpcode
import dev.jason.gboardpatches.patches.gboard.shared.mutableClass
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallEmitter
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallId
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD
import java.util.logging.Logger

/**
 * Android's own interface keeps its name in every Gboard release, so the calls are found by
 * reference and nothing here needs porting.
 */
internal val gboardCustomStickersAppSizePatch = bytecodePatch(
    description = "Lets Custom Stickers resize a sticker for the app it is sent to.",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(gboardPatchesExtensionCarrierPatch)

    execute {
        val owners = mutableListOf<String>()
        classDefForEach { owner ->
            // The extension makes the real call itself.
            if (!owner.type.startsWith(EXTENSION_PREFIX) &&
                owner.methods.any { it.commitContentCalls().isNotEmpty() }
            ) {
                owners.add(owner.type)
            }
        }
        // Stickers still send without this, only never resized: not worth failing the patch.
        if (owners.isEmpty()) {
            Logger.getLogger("GboardCustomStickers")
                .warning("No commitContent call found; stickers keep one size in every app")
        }
        owners.forEach { type ->
            mutableClass(type).methods.forEach { it.routeCommitContentCalls() }
        }
    }
}

private fun Method.commitContentCalls(): List<Int> =
    implementation?.instructions?.withIndex()?.filter { it.value.isCommitContentCall() }
        ?.map { it.index }.orEmpty()

private fun Instruction.isCommitContentCall(): Boolean =
    (isOpcode("INVOKE_INTERFACE") || isOpcode("INVOKE_INTERFACE_RANGE")) &&
        isMethodReference(COMMIT_CONTENT)

/** Same registers and same result, so the instructions around the call stay valid. */
internal fun MutableMethod.routeCommitContentCalls() {
    commitContentCalls().forEach { index ->
        val registers = when (val call = implementation!!.instructions[index]) {
            is RegisterRangeInstruction ->
                "v${call.startRegister} .. v${call.startRegister + call.registerCount - 1}"
            is FiveRegisterInstruction ->
                "v${call.registerC}, v${call.registerD}, v${call.registerE}, v${call.registerF}"
            else -> error("Unexpected commitContent call in $definingClass->$name")
        }
        replaceInstruction(
            index,
            RuntimeCallEmitter.invoke(
                RuntimeCallId.CUSTOM_STICKERS_APP_SIZE_COMMIT_CONTENT,
                registers,
            ),
        )
    }
}

private const val EXTENSION_PREFIX = "Ldev/jason/gboardpatches/"
private const val COMMIT_CONTENT =
    "Landroid/view/inputmethod/InputConnection;->commitContent(" +
        "Landroid/view/inputmethod/InputContentInfo;ILandroid/os/Bundle;)Z"
