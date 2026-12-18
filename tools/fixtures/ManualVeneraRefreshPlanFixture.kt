package com.example.source.js

import com.example.source.js.ManualVeneraRefreshPlan.Decision
import com.example.source.js.ManualVeneraRefreshPlan.Installed
import com.example.source.js.ManualVeneraRefreshPlan.Intent
import com.example.source.js.ManualVeneraRefreshPlan.KeptBecause
import com.example.source.js.ManualVeneraRefreshPlan.Owner
import com.example.source.js.ManualVeneraRefreshPlan.PreviewState
import com.example.source.js.ManualVeneraRefreshPlan.ValidatedArtifact

private const val SINGLE = "js_copy_manga"
private const val MULTI = "js_copy_manga_multi_accounts"
private const val LOCAL = "js_import_00000000000000000000000000000000"
private val legacy = linkedSetOf(SINGLE, MULTI, "js_hot_manga", "js_picacg", "js_nhentai", "js_ehentai",
    "js_wnacg", "js_jm", "js_hitomi", "js_comick", "js_manwaba", "js_goda", "js_mxs", "js_manhuaren",
    "js_hcomic", "js_mycomic")

private fun digest(seed: Char) = seed.toString().repeat(64)
private fun artifact(id: String, seed: Char = 'b', version: String = "2.10-preview") = digest(seed).let { sha ->
    ValidatedArtifact(id.removePrefix("js_"), version, true, "venera_$sha.js", sha)
}
private fun row(id: String, owner: Owner = Owner.LEGACY_VENERA): Installed =
    Installed(id, owner, "1.4", "old-${id.removePrefix("js_")}.js", null)

private val baseline = legacy.map { row(it) } + listOf(row(LOCAL, Owner.LOCAL_IMPORT),
    row("js_aimanhua", Owner.APK), row("js_workshop", Owner.OTHER_LOCAL))

private fun plan(
    id: String = SINGLE,
    index: String? = id.removePrefix("js_"),
    file: ValidatedArtifact? = artifact(id),
    local: List<Installed> = baseline,
    intent: Intent = Intent.EXPLICIT_SOURCE_SELECTION,
) = ManualVeneraRefreshPlan.decide(intent, id, index, local, legacy, file)

private fun keep(expected: KeptBecause, decision: Decision, local: List<Installed> = baseline) {
    check(decision == Decision.Keep(expected)) { "$expected != $decision" }
    val preview = ManualVeneraRefreshPlan.preview(local, decision)
    check(preview.state == PreviewState.UNCHANGED && preview.records === local)
}

fun main() {
    val cases = listOf<Pair<String, () -> Unit>>(
        "ordinary copy replaces exactly one of sixteen; no ancillary local state is input" to {
            check(legacy.size == 16)
            val decision = plan() as Decision.Replace
            val preview = ManualVeneraRefreshPlan.preview(baseline, decision)
            check(decision.compatibility == ManualVeneraRefreshPlan.Compatibility.STATIC_ONLY_SAVED_IDS_UNVERIFIED)
            check(preview.state == PreviewState.REPLACED && preview.records.map { it.sourceId } == baseline.map { it.sourceId })
            check(preview.records.single { it.sourceId == SINGLE }.version == "2.10-preview")
            check(preview.records.filterNot { it.sourceId == SINGLE }.zip(baseline.filterNot { it.sourceId == SINGLE })
                .all { (after, before) -> after === before })
        },
        "the multi-account key independently targets the multi-account row and never ordinary copy" to {
            val decision = plan(id = MULTI) as Decision.Replace
            val preview = ManualVeneraRefreshPlan.preview(baseline, decision)
            check(preview.records.single { it.sourceId == SINGLE } === baseline.single { it.sourceId == SINGLE })
            check(preview.records.single { it.sourceId == MULTI }.version == "2.10-preview")
        },
        "manual-ordinary and failed-multi do not share a payload or borrow the updated version" to {
            val afterRegular = ManualVeneraRefreshPlan.preview(baseline, plan()).records
            keep(KeptBecause.NO_VALIDATED_ARTIFACT, plan(id = MULTI, file = null, local = afterRegular), afterRegular)
            check(afterRegular.single { it.sourceId == MULTI }.version == "1.4")
            check(afterRegular.single { it.sourceId == SINGLE }.version == "2.10-preview")
        },
        "background and official catalogue intent never become a manual source replacement" to {
            keep(KeptBecause.NOT_EXPLICIT, plan(intent = Intent.BACKGROUND))
            keep(KeptBecause.NOT_EXPLICIT, plan(intent = Intent.OFFICIAL_CATALOG))
        },
        "exact index and Acorn declared keys are independently checked without case/suffix/whitespace repair" to {
            keep(KeptBecause.INDEX_KEY_MISMATCH, plan(index = "copy_manga_multi_accounts"))
            keep(KeptBecause.INDEX_KEY_MISMATCH, plan(index = null))
            keep(KeptBecause.INDEX_KEY_MISMATCH, plan(index = "copy_manga "))
            keep(KeptBecause.DECLARED_KEY_MISMATCH, plan(file = artifact(MULTI)))
            keep(KeptBecause.DECLARED_KEY_MISMATCH, plan(id = MULTI, file = artifact(SINGLE)))
            keep(KeptBecause.DECLARED_KEY_MISMATCH, plan(file = artifact(SINGLE).copy(declaredKey = "COPY_MANGA")))
        },
        "unknown, generic, bundled, and imported IDs are not legacy targets" to {
            listOf("copy_manga", "js_copy_manga ", "repo_copy_manga", "js_aimanhua", LOCAL, "js_future_legacy").forEach {
                keep(KeptBecause.NOT_MANAGED_LEGACY_ID, plan(id = it))
            }
        },
        "missing, ambiguous and local-owned same-ID records cannot be created or replaced" to {
            val absent = baseline.filterNot { it.sourceId == SINGLE }
            keep(KeptBecause.LOCAL_SELECTION_ABSENT, plan(local = absent), absent)
            val duplicate = baseline + row(SINGLE, Owner.LOCAL_IMPORT)
            keep(KeptBecause.LOCAL_SELECTION_AMBIGUOUS, plan(local = duplicate), duplicate)
            val localOwned = absent + row(SINGLE, Owner.LOCAL_IMPORT)
            keep(KeptBecause.NOT_LEGACY_OWNED, plan(local = localOwned), localOwned)
        },
        "noncanonical metadata and ineffective static declarations fail closed" to {
            val base = artifact(SINGLE)
            listOf(base.copy(hasSearchDeclaration = false), base.copy(stagedBlobSha256 = "0"),
                base.copy(stagedFilename = "unbound.js"), base.copy(stagedFilename = artifact(MULTI, 'c').stagedFilename),
                base.copy(staticVersion = ""), base.copy(staticVersion = " 2.0"), base.copy(staticVersion = "2\t0"),
                base.copy(staticVersion = "0".repeat(65))).forEach { keep(KeptBecause.INVALID_STATIC_METADATA, plan(file = it)) }
        },
        "known artifact bytes do not update twice or accept metadata conflict" to {
            val installed = ManualVeneraRefreshPlan.preview(baseline, plan()).records
            keep(KeptBecause.IDENTICAL_ARTIFACT, plan(local = installed), installed)
            keep(KeptBecause.IDENTICAL_BYTES_VERSION_CONFLICT,
                plan(local = installed, file = artifact(SINGLE, version = "3")), installed)
        },
        "static version is opaque; changed bytes can carry the same version without claiming compatibility" to {
            val decision = plan(file = artifact(SINGLE, version = "1.4")) as Decision.Replace
            check(decision.expected.version == decision.next.version && decision.next.storedSha256 == digest('b'))
            check(decision.compatibility == ManualVeneraRefreshPlan.Compatibility.STATIC_ONLY_SAVED_IDS_UNVERIFIED)
        },
        "stale selected records never replace; concurrent changes to another key survive a valid preview" to {
            val decision = plan()
            val stale = baseline.map { if (it.sourceId == SINGLE) it.copy(version = "changed outside plan") else it }
            val removed = baseline.filterNot { it.sourceId == SINGLE }
            val collision = baseline + row(SINGLE)
            for (fresh in listOf(stale, removed, collision)) {
                val preview = ManualVeneraRefreshPlan.preview(fresh, decision)
                check(preview.state == PreviewState.STALE_SELECTION && preview.records === fresh)
            }
            val sibling = baseline.map { if (it.sourceId == MULTI) it.copy(version = "concurrent change") else it }
            val after = ManualVeneraRefreshPlan.preview(sibling, decision)
            check(after.state == PreviewState.REPLACED)
            check(after.records.single { it.sourceId == MULTI } === sibling.single { it.sourceId == MULTI })
        },
    )
    cases.forEach { (name, test) -> test(); println("PASS $name") }
    println("Verified ${cases.size}/${cases.size} standalone metadata cases; no Android classes, JS, I/O, or network in reducer.")
}
