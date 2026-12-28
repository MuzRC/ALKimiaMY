package com.muzrc.alkimiamy.core.achievement

data class AchievementSpec(
    val id: String,
    val title: String,
    val description: String,
    val group: String, // "discovery" | "mastery" | "secret"
    val icon: String,
    val unitSuffix: String,
    val thresholds: List<Int>
)

data class PlayerRankInfo(
    val title: String,
    val levelIndex: Int,
    val currentThreshold: Int,
    val nextThreshold: Int?
)

data class AvatarOption(
    val id: String,
    val emoji: String,
    val label: String
)

data class AvatarFrameSpec(
    val id: String,
    val title: String,
    val requiredClaimedTiers: Int
)

object AchievementDefinitions {

    val TIER_NAMES: List<String> = listOf(
        "Locked", "Bronze", "Silver", "Gold", "Platinum", "Mythic"
    )

    val AVATARS: List<AvatarOption> = listOf(
        AvatarOption("flask", "\u2697\uFE0F", "Alchemist"),
        AvatarOption("fire", "\uD83D\uDD25", "Flame"),
        AvatarOption("water", "\uD83D\uDCA7", "Droplet"),
        AvatarOption("leaf", "\uD83C\uDF3F", "Botanist"),
        AvatarOption("star", "\u2B50", "Star"),
        AvatarOption("rocket", "\uD83D\uDE80", "Voyager"),
        AvatarOption("moon", "\uD83C\uDF19", "Lunar"),
        AvatarOption("bolt", "\u26A1", "Spark"),
        AvatarOption("gem", "\uD83D\uDC8E", "Crystal"),
        AvatarOption("owl", "\uD83E\uDD89", "Sage"),
        AvatarOption("orb", "\uD83D\uDD2E", "Mystic"),
        AvatarOption("earth", "\uD83C\uDF0D", "Terran"),
        AvatarOption("sun", "\u2600\uFE0F", "Solar"),
        AvatarOption("crown", "\uD83D\uDC51", "Monarch"),
        AvatarOption("dragon", "\uD83D\uDC09", "Dragon"),
        AvatarOption("robot", "\uD83E\uDD16", "Automaton")
    )

    val AVATAR_FRAMES: List<AvatarFrameSpec> = listOf(
        AvatarFrameSpec("clean", "Clean Ring", 0),
        AvatarFrameSpec("bronze", "Bronze Ring", 3),
        AvatarFrameSpec("silver", "Silver Ring", 12),
        AvatarFrameSpec("gold", "Gold Ring", 25),
        AvatarFrameSpec("platinum", "Platinum Ring", 45),
        AvatarFrameSpec("cosmic", "Cosmic Halo", 75)
    )

    private val RANKS: List<Pair<Int, String>> = listOf(
        0 to "Novice",
        50 to "Apprentice",
        150 to "Researcher",
        400 to "Alchemist",
        800 to "Senior Alchemist",
        1500 to "Master",
        3000 to "Grand Architect",
        5000 to "Mythic Creator"
    )

    val ALL: List<AchievementSpec> = listOf(
        // --- Discovery (7 tracks) ---
        AchievementSpec(
            id = "total_elements",
            title = "Grand Collector",
            description = "Discover unique elements in your lab",
            group = "discovery",
            icon = "\u2728",
            unitSuffix = "",
            thresholds = listOf(1, 100, 300, 1000, 3000)
        ),
        AchievementSpec(
            id = "total_crafts",
            title = "Relentless Brewer",
            description = "Perform total crafting attempts",
            group = "discovery",
            icon = "\u2697\uFE0F",
            unitSuffix = "",
            thresholds = listOf(25, 250, 1000, 5000, 20000)
        ),
        AchievementSpec(
            id = "hex_architect",
            title = "Hex Architect",
            description = "Complete 3 to 6 element mixes in Hex Forge",
            group = "discovery",
            icon = "\u269B\uFE0F",
            unitSuffix = "",
            thresholds = listOf(5, 25, 75, 200, 500)
        ),
        AchievementSpec(
            id = "base_completion",
            title = "Pure Alchemist",
            description = "Complete classic offline recipes",
            group = "discovery",
            icon = "\uD83D\uDCD6",
            unitSuffix = "%",
            thresholds = listOf(10, 25, 50, 75, 100)
        ),
        AchievementSpec(
            id = "ai_discoveries",
            title = "Beyond the Book",
            description = "Discover AI-forged elements in Hybrid mode",
            group = "discovery",
            icon = "\uD83D\uDE80",
            unitSuffix = "",
            thresholds = listOf(1, 50, 250, 1000, 3000)
        ),
        AchievementSpec(
            id = "max_tier",
            title = "Deep Chain",
            description = "Reach higher crafting tier depth",
            group = "discovery",
            icon = "\u26D3\uFE0F",
            unitSuffix = "",
            thresholds = listOf(3, 8, 15, 25, 35)
        ),
        AchievementSpec(
            id = "daily_streak",
            title = "Devoted Scholar",
            description = "Discover elements across consecutive days",
            group = "discovery",
            icon = "\uD83D\uDD25",
            unitSuffix = "d",
            thresholds = listOf(3, 7, 14, 30, 90)
        ),

        // --- Mastery (8 category tracks) ---
        AchievementSpec(
            id = "cat_water",
            title = "Oceanographer",
            description = "Discover Water category elements",
            group = "mastery",
            icon = "\uD83D\uDCA7",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_fire",
            title = "Pyromancer",
            description = "Discover Fire category elements",
            group = "mastery",
            icon = "\uD83D\uDD25",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_earth",
            title = "Geomancer",
            description = "Discover Earth category elements",
            group = "mastery",
            icon = "\uD83C\uDF0D",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_wind",
            title = "Tempest Caller",
            description = "Discover Wind category elements",
            group = "mastery",
            icon = "\uD83D\uDCA8",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_life",
            title = "Biologist",
            description = "Discover Life category elements",
            group = "mastery",
            icon = "\uD83C\uDF3F",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_human",
            title = "Historian",
            description = "Discover Human & Culture elements",
            group = "mastery",
            icon = "\uD83C\uDFDB\uFE0F",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_tech",
            title = "Technomancer",
            description = "Discover Tech & Science elements",
            group = "mastery",
            icon = "\u2699\uFE0F",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),
        AchievementSpec(
            id = "cat_cosmic",
            title = "Astronomer",
            description = "Discover Cosmic category elements",
            group = "mastery",
            icon = "\u2B50",
            unitSuffix = "",
            thresholds = listOf(10, 30, 75, 150, 250)
        ),

        // --- Secret / Special Grimoire (5 tracks) ---
        AchievementSpec(
            id = "secret_grimoire",
            title = "Secret Grimoire",
            description = "Unlock the 6 legendary 5–6 element secret recipes",
            group = "secret",
            icon = "\uD83D\uDCDC",
            unitSuffix = "",
            thresholds = listOf(1, 2, 3, 4, 6)
        ),
        AchievementSpec(
            id = "double_trouble",
            title = "Double Trouble",
            description = "Combine identical elements in the forge",
            group = "secret",
            icon = "\u2728",
            unitSuffix = "",
            thresholds = listOf(1, 10, 50, 150, 500)
        ),
        AchievementSpec(
            id = "clean_freak",
            title = "Clean Freak",
            description = "Sweep the Hex Forge clean",
            group = "secret",
            icon = "\uD83D\uDCA8",
            unitSuffix = "",
            thresholds = listOf(5, 25, 75, 200, 500)
        ),
        AchievementSpec(
            id = "stubborn_mind",
            title = "Stubborn Mind",
            description = "Persist through failed experiments",
            group = "secret",
            icon = "\uD83D\uDCA5",
            unitSuffix = "",
            thresholds = listOf(10, 50, 150, 400, 1000)
        ),
        AchievementSpec(
            id = "offline_streak",
            title = "Pure Lab",
            description = "Discover consecutive elements in Offline mode",
            group = "secret",
            icon = "\uD83D\uDD12",
            unitSuffix = "",
            thresholds = listOf(5, 20, 50, 100, 200)
        )
    )

    val BY_ID: Map<String, AchievementSpec> = ALL.associateBy { it.id }

    fun computeTier(spec: AchievementSpec, value: Int): Int {
        var tier = 0
        for (threshold in spec.thresholds) {
            if (value >= threshold) tier++ else break
        }
        return tier
    }

    fun rankForDiscoveredCount(count: Int): PlayerRankInfo {
        var idx = 0
        for (i in RANKS.indices) {
            if (count >= RANKS[i].first) idx = i else break
        }
        val next = if (idx + 1 < RANKS.size) RANKS[idx + 1].first else null
        return PlayerRankInfo(
            title = RANKS[idx].second,
            levelIndex = idx,
            currentThreshold = RANKS[idx].first,
            nextThreshold = next
        )
    }

    fun avatarById(id: String): AvatarOption =
        AVATARS.firstOrNull { it.id == id } ?: AVATARS.first()

    fun isFrameUnlocked(frameId: String, totalClaimedTiers: Int): Boolean {
        val spec = AVATAR_FRAMES.firstOrNull { it.id == frameId } ?: return false
        return totalClaimedTiers >= spec.requiredClaimedTiers
    }
}
