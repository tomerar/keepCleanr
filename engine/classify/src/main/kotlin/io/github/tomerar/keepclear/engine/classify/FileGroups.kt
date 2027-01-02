// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.engine.classify

import io.github.tomerar.keepclear.core.model.Category
import io.github.tomerar.keepclear.engine.scan.inventory.ContentVersion
import io.github.tomerar.keepclear.engine.scan.inventory.ReviewDecision
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * What a file is, by the end of its name only. That orders a list; it says nothing about what is really inside,
 * whether an app is installed, or whether a file may go. Stored by name (MIG-2).
 */
enum class FileType(private vararg val extensions: String) {
    PHOTOS("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "dng", "tif", "tiff"),
    VIDEOS("mp4", "m4v", "mov", "3gp", "3g2", "mkv", "webm", "avi", "mts", "m2ts"),
    AUDIO("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr"),
    DOCUMENTS(
        "pdf",
        "doc",
        "docx",
        "odt",
        "rtf",
        "txt",
        "md",
        "xls",
        "xlsx",
        "ods",
        "csv",
        "ppt",
        "pptx",
        "odp",
        "epub",
    ),
    ARCHIVES("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst"),
    INSTALLERS("apk", "apks", "apkm", "xapk"),
    OTHER,
    ;

    companion object {
        fun of(path: String): FileType {
            val name = path.substringAfterLast('/')
            val extension = name.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { extension in it.extensions } ?: OTHER
        }
    }
}

/** Where a file is, by its folder on the phone or a card. Stored by name (MIG-2). */
enum class FilePlace {
    ANYWHERE,
    DOWNLOADS,
    CAMERA,
    SCREENSHOTS,
    WHATSAPP,
    TELEGRAM,
    ;

    fun contains(path: String): Boolean {
        val folders = path.lowercase(Locale.ROOT).split('/').filter { it.isNotEmpty() }.dropLast(1)
        // /storage/emulated/0/… on the phone, /storage/<card>/… on a card.
        val inside = folders.drop(if (folders.getOrNull(1) == "emulated") 3 else 2)
        return when (this) {
            ANYWHERE -> true
            DOWNLOADS -> inside.firstOrNull() in setOf("download", "downloads")
            SCREENSHOTS -> "screenshots" in inside.take(2)
            CAMERA -> inside.firstOrNull() == "dcim" && "screenshots" !in inside
            WHATSAPP -> inside.any { it == "whatsapp" || it == "com.whatsapp" || it == "whatsapp business" }
            TELEGRAM -> inside.any { it == "telegram" }
        }
    }
}

/**
 * One group the user made (maintenance S8b): a way to look at files, and nothing else. It never moves, deletes or
 * protects a file, and being in a group allows no action. All conditions have to hold; [types] empty means any.
 */
data class GroupRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val types: Set<FileType> = emptySet(),
    val place: FilePlace = FilePlace.ANYWHERE,
    val minBytes: Long = 0,
    /** In days of 24 hours since the file last changed, so the time zone never moves a file in or out. */
    val olderThanDays: Int = 0,
    val nameHas: String = "",
    /** Files the user took out of this group, by path. */
    val excluded: Set<String> = emptySet(),
) {
    /** A group of "everything" says nothing, and its name is how the user finds it. */
    val isValid: Boolean
        get() = name.isNotBlank() && name.length <= MAX_NAME && nameHas.length <= MAX_NAME && minBytes >= 0 &&
            olderThanDays >= 0 && excluded.size <= MAX_EXCLUDED && hasCondition

    val hasCondition: Boolean
        get() = types.isNotEmpty() || place != FilePlace.ANYWHERE || minBytes > 0 || olderThanDays > 0 ||
            nameHas.isNotBlank()

    fun matches(path: String, size: Long, mtimeMillis: Long, now: Long): Boolean =
        (types.isEmpty() || FileType.of(path) in types) && place.contains(path) && size >= minBytes &&
            (olderThanDays == 0 || (mtimeMillis > 0 && now - mtimeMillis >= olderThanDays * DAY_MILLIS)) &&
            (nameHas.isBlank() || path.substringAfterLast('/').contains(nameHas.trim(), ignoreCase = true))

    companion object {
        const val MAX_NAME = 60
        const val MAX_EXCLUDED = 1_000
        const val MAX_RULES = 50
        private const val DAY_MILLIS = 86_400_000L
    }
}

/** What one group shows now. Worked out from the latest scan every time; which files matched is never stored. */
data class FileGroup(
    val rule: GroupRule,
    /** Largest first. */
    val items: List<ClassifiedItem> = emptyList(),
    /** Matching files the user took out of the group. */
    val excluded: List<ClassifiedItem> = emptyList(),
    /** Files whose reminder has come, out of [items]. */
    val due: Set<String> = emptySet(),
    /** Files the user will be reminded about later, out of [items]. */
    val later: Set<String> = emptySet(),
) {
    val total: Total get() = items.fold(Total()) { t, i -> t + i }
}

object FileGroups {
    /**
     * Turned-off groups stay in the list, empty. A file can be in several groups: each counts it, and [together]
     * counts it once. Files in a bin, other apps' own folders and protected files are in none.
     */
    fun of(
        rules: List<GroupRule>,
        summary: ClassificationSummary,
        decisions: Map<String, ReviewDecision>,
        now: Long,
    ): List<FileGroup> {
        val files = if (rules.none { it.enabled }) emptyList() else visible(summary)
        return rules.map { rule -> if (rule.enabled) group(rule, files, decisions, now) else FileGroup(rule) }
    }

    /** What [rule] would show, for the preview while it is edited, also when it is turned off. */
    fun preview(rule: GroupRule, summary: ClassificationSummary, now: Long): FileGroup =
        if (rule.hasCondition) group(rule, visible(summary), emptyMap(), now) else FileGroup(rule)

    /** Every file once, however many groups it is in. */
    fun together(groups: List<FileGroup>): Total =
        groups.asSequence().flatMap { it.items }.distinctBy { it.item.path }.fold(Total()) { t, i -> t + i }

    /** Files whose reminder has come, each once. */
    fun due(groups: List<FileGroup>): Set<String> = groups.flatMapTo(LinkedHashSet()) { it.due }

    /** When the next reminder comes; null when none is set. */
    fun nextDueAt(groups: List<FileGroup>, decisions: Map<String, ReviewDecision>): Long? =
        groups.asSequence().flatMap { it.later }.mapNotNull { decisions[it]?.dueAt }.minOrNull()

    private fun visible(summary: ClassificationSummary): List<ClassifiedItem> = summary.groups
        .filter { it.category != Category.PROTECTED && it.ruleId != AppContent.RULE_ID }
        .flatMap { it.items }.filter { !it.item.isTrashed }.distinctBy { it.item.path }

    private fun group(
        rule: GroupRule,
        files: List<ClassifiedItem>,
        decisions: Map<String, ReviewDecision>,
        now: Long,
    ): FileGroup {
        val (out, items) = files.filter { rule.matches(it.item.path, it.item.size, it.item.mtimeMillis, now) }
            .sortedWith(compareByDescending<ClassifiedItem> { it.item.size }.thenBy { it.item.path })
            .partition { it.item.path in rule.excluded }
        // A reminder belongs to one version of a file: a changed file has none until the user sets it again.
        val reminders = items.mapNotNull { i ->
            decisions[i.item.path]?.takeIf {
                it.kind == ReviewDecision.Kind.LATER && it.version.sameAs(ContentVersion.of(i.item))
            }
        }
        val (due, later) = reminders.partition { now >= (it.dueAt ?: 0) || now < it.decidedAt }
        return FileGroup(rule, items, out, due.mapTo(LinkedHashSet()) { it.path }, later.mapTo(HashSet()) { it.path })
    }
}

/** The groups as text, versioned (MIG-2/3). Only the user's own settings: never which files matched. */
object GroupRulesFormat {
    private const val VERSION = 1

    sealed interface Read {
        data class Ok(val rules: List<GroupRule>) : Read

        /** Unreadable, or written by a newer KeepClear: kept as it is until the user decides to start over. */
        data object Unreadable : Read
    }

    fun write(rules: List<GroupRule>): String = buildJsonObject {
        put("v", VERSION)
        put(
            "groups",
            JsonArray(
                rules.map { r ->
                    buildJsonObject {
                        put("id", r.id)
                        put("name", r.name)
                        put("enabled", r.enabled)
                        put("types", JsonArray(r.types.sorted().map { JsonPrimitive(it.name) }))
                        put("place", r.place.name)
                        put("minBytes", r.minBytes)
                        put("olderThanDays", r.olderThanDays)
                        put("nameHas", r.nameHas)
                        put("excluded", JsonArray(r.excluded.sorted().map { JsonPrimitive(it) }))
                    }
                },
            ),
        )
    }.toString()

    fun read(text: String?): Read {
        if (text.isNullOrBlank()) return Read.Ok(emptyList())
        return try {
            val root = Json.parseToJsonElement(text).jsonObject
            require(root.getValue("v").jsonPrimitive.int == VERSION)
            val rules = root.getValue("groups").jsonArray.map { rule(it.jsonObject) }
            require(rules.size <= GroupRule.MAX_RULES && rules.map { it.id }.toSet().size == rules.size)
            Read.Ok(rules)
        } catch (e: IllegalArgumentException) {
            // Also SerializationException, an unknown name and a number that isn't one.
            Read.Unreadable
        } catch (e: NoSuchElementException) {
            Read.Unreadable
        }
    }

    private fun rule(o: JsonObject) = GroupRule(
        id = o.getValue("id").jsonPrimitive.content,
        name = o.getValue("name").jsonPrimitive.content,
        enabled = o.getValue("enabled").jsonPrimitive.boolean,
        types = o.getValue("types").jsonArray.mapTo(LinkedHashSet()) { FileType.valueOf(it.jsonPrimitive.content) },
        place = FilePlace.valueOf(o.getValue("place").jsonPrimitive.content),
        minBytes = o.getValue("minBytes").jsonPrimitive.long,
        olderThanDays = o.getValue("olderThanDays").jsonPrimitive.int,
        nameHas = o.getValue("nameHas").jsonPrimitive.content,
        excluded = o.getValue("excluded").jsonArray.mapTo(LinkedHashSet()) { it.jsonPrimitive.content },
    ).also { require(it.isValid) }
}
