package com.local.slidebox.data.sync

import java.security.MessageDigest

object SyncPlanFingerprint {
    fun from(plan: SyncExecutionPlan): String {
        val semanticById = plan.operations.associate { operation ->
            operation.id to operation.semanticFingerprintLine()
        }
        val operationLines = plan.operations.map { operation ->
            val prerequisites = operation.prerequisiteOperationIds
                .map { prerequisiteId -> semanticById[prerequisiteId] ?: "missing:$prerequisiteId" }
                .sorted()
                .joinToString("\u0002")
            "${operation.semanticFingerprintLine()}\u0003$prerequisites"
        }.sorted()
        val ruleModeLines = plan.ruleModesById.entries
            .map { (ruleId, mode) -> "$ruleId:${mode.name}" }
            .sorted()
        val protectedLines = plan.protectedItemCountsByRule.entries
            .map { (ruleId, count) -> "$ruleId:$count" }
            .sorted()
        val canonical = buildList {
            addAll(operationLines)
            // Bind the reviewed identities, never the number or names of deferred additions.
            for ((ruleId, album) in plan.reviewedAlbums.toSortedMap()) {
                for ((name, id) in album.idsByName.toSortedMap()) {
                    add("media:$ruleId\u0000$id\u0000$name")
                }
            }
            add("warnings:${plan.warnings.sorted().joinToString("\u0002")}")
            add("errors:${plan.errors.map { it.format() }.sorted().joinToString("\u0002")}")
            add("modes:${ruleModeLines.joinToString("\u0002")}")
            add("protected:${protectedLines.joinToString("\u0002")}")
        }.joinToString("\u0001")
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun SyncOperation.semanticFingerprintLine(): String = listOf(
        ruleId,
        accountId,
        targetId,
        type.name,
        riskType.name,
        sourcePath.orEmpty(),
        destinationPath.orEmpty(),
        displayName,
        size.toString(),
        sourceModifiedAt?.toString().orEmpty(),
        destinationSize?.toString().orEmpty(),
        destinationModifiedAt?.toString().orEmpty(),
        conflictPath.orEmpty(),
        replacedAlbumKey.orEmpty(), matchingRemoteHash.orEmpty()
    ).joinToString("\u0000")
}
