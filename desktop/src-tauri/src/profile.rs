use crate::db::AppDb;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

pub const XP_PER_CHAPTER: i64 = 10;

pub fn xp_for_level(level: i64) -> i64 {
    if level <= 1 {
        0
    } else {
        (100.0 * (level as f64).powf(1.5)) as i64
    }
}

pub fn level_from_total_xp(total_xp: i64) -> i64 {
    let mut level = 1i64;
    let mut spent = 0i64;
    while level < 200 {
        let need = xp_for_level(level + 1);
        if spent + need > total_xp {
            break;
        }
        spent += need;
        level += 1;
    }
    level
}

pub fn current_level_progress_xp(total_xp: i64, level: i64) -> i64 {
    let mut spent = 0i64;
    for lv in 2..=level {
        spent += xp_for_level(lv);
    }
    (total_xp - spent).max(0)
}

pub fn rank_name(level: i64) -> &'static str {
    if level >= 50 {
        "Mítico"
    } else if level >= 30 {
        "Lenda"
    } else if level >= 20 {
        "Mestre"
    } else if level >= 12 {
        "Especialista"
    } else if level >= 6 {
        "Veterano"
    } else if level >= 3 {
        "Experiente"
    } else {
        "Novato"
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShowcaseProfile {
    pub display_name: String,
    pub bio: String,
    pub avatar_path: String,
    pub banner_path: String,
    #[serde(default)]
    pub featured_achievements: Vec<String>,
    #[serde(default = "default_true")]
    pub show_name: bool,
    #[serde(default = "default_true")]
    pub show_bio: bool,
    #[serde(default = "default_true")]
    pub show_avatar: bool,
    #[serde(default = "default_true")]
    pub show_stats: bool,
    #[serde(default = "default_true")]
    pub show_level_xp: bool,
    #[serde(default = "default_true")]
    pub show_achievements: bool,
    #[serde(default = "default_true")]
    pub gamification_enabled: bool,
}

fn default_true() -> bool {
    true
}

impl Default for ShowcaseProfile {
    fn default() -> Self {
        Self {
            display_name: "Leitor Nox".into(),
            bio: "".into(),
            avatar_path: "".into(),
            banner_path: "".into(),
            featured_achievements: vec![],
            show_name: true,
            show_bio: true,
            show_avatar: true,
            show_stats: true,
            show_level_xp: true,
            show_achievements: true,
            gamification_enabled: true,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AchievementView {
    pub id: String,
    pub category: String, // manga | anime | novel | general | secret
    pub rarity: String,   // COMMON | UNCOMMON | RARE | EPIC | LEGENDARY | MYTHIC
    pub title: String,
    pub description: String,
    pub progress: i64,
    pub target: i64,
    pub xp_reward: i64,
    pub unlocked: bool,
    pub is_secret: bool,
    pub is_hidden: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StreakDayView {
    pub date: String,
    pub label: String,
    pub active: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShowcaseStats {
    pub library_total: i64,
    pub completed_total: i64,
    pub chapters_read: i64,
    pub episodes_watched: i64,
    pub novel_chapters_read: i64,
    pub manga_library: i64,
    pub anime_library: i64,
    pub novel_library: i64,
    pub manga_completed: i64,
    pub anime_completed: i64,
    pub novel_completed: i64,
    pub unlocked_count: i64,
    pub total_achievements: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShowcaseSnapshot {
    pub profile: ShowcaseProfile,
    pub level: i64,
    pub rank: String,
    pub total_xp: i64,
    pub current_level_xp: i64,
    pub next_level_xp: i64,
    pub current_streak: i64,
    pub longest_streak: i64,
    pub last_5_days: Vec<StreakDayView>,
    pub stats: ShowcaseStats,
    pub achievements: Vec<AchievementView>,
}

struct AchDef {
    id: &'static str,
    cat: &'static str,
    rarity: &'static str,
    title: &'static str,
    desc: &'static str,
    target: i64,
    xp: i64,
    secret: bool,
    hidden: bool,
}

fn ach_catalog() -> Vec<AchDef> {
    let mut v = Vec::with_capacity(116);
    let mut add = |id, cat, rarity, title, desc, target, xp, secret, hidden| {
        v.push(AchDef { id, cat, rarity, title, desc, target, xp, secret, hidden });
    };
    // MANGA (10)
    add("first_chapter", "manga", "COMMON", "Primeiro Capítulo", "Leia seu primeiro capítulo de mangá", 1, 10, false, false);
    add("read_10_chapters", "manga", "COMMON", "Leitor Iniciante", "Leia 10 capítulos de mangá", 10, 25, false, false);
    add("read_50_chapters", "manga", "UNCOMMON", "Leitor Dedicado", "Leia 50 capítulos de mangá", 50, 75, false, false);
    add("read_100_chapters", "manga", "UNCOMMON", "Centenário", "Leia 100 capítulos de mangá", 100, 100, false, false);
    add("read_500_chapters", "manga", "RARE", "Veterano de Mangá", "Leia 500 capítulos de mangá", 500, 250, false, false);
    add("read_1000_chapters", "manga", "EPIC", "Mestre de Mangá", "Leia 1.000 capítulos de mangá", 1000, 500, false, false);
    add("complete_1_manga", "manga", "COMMON", "Primeira Obra Concluída", "Conclua 1 mangá", 1, 25, false, false);
    add("complete_10_manga", "manga", "UNCOMMON", "Colecionador de Finais", "Conclua 10 mangás", 10, 75, false, false);
    add("complete_50_manga", "manga", "RARE", "Enciclopédia de Mangá", "Conclua 50 mangás", 50, 200, false, false);
    add("read_long_manga", "manga", "UNCOMMON", "Longa Jornada", "Leia ou adicione um mangá longo (200+ cap.)", 1, 100, false, false);
    // NOVEL (11)
    add("first_novel_chapter", "novel", "COMMON", "Primeira Página", "Leia seu primeiro capítulo de novel", 1, 10, false, false);
    add("read_10_novel_chapters", "novel", "COMMON", "Aprendiz de Novels", "Leia 10 capítulos de novel", 10, 25, false, false);
    add("read_50_novel_chapters", "novel", "UNCOMMON", "Devoto das Letras", "Leia 50 capítulos de novel", 50, 75, false, false);
    add("read_100_novel_chapters", "novel", "UNCOMMON", "Erudito", "Leia 100 capítulos de novel", 100, 100, false, false);
    add("read_500_novel_chapters", "novel", "RARE", "Arquivista", "Leia 500 capítulos de novel", 500, 250, false, false);
    add("read_1000_novel_chapters", "novel", "EPIC", "Bibliotecário Supremo", "Leia 1.000 capítulos de novel", 1000, 500, false, false);
    add("complete_1_novel", "novel", "COMMON", "Primeiro Romance", "Conclua 1 novel", 1, 25, false, false);
    add("complete_10_novel", "novel", "UNCOMMON", "Dez Mundos", "Conclua 10 novels", 10, 75, false, false);
    add("complete_50_novel", "novel", "RARE", "Sábio Literário", "Conclua 50 novels", 50, 200, false, false);
    add("read_long_novel", "novel", "UNCOMMON", "Tomo Gigante", "Leia ou adicione uma novel longa (100+ cap.)", 1, 100, false, false);
    add("save_5_quotes", "novel", "RARE", "Colecionador de Citações", "Salve 5 citações de novels", 5, 150, false, true);
    // ANIME (9)
    add("first_episode", "anime", "COMMON", "Primeiro Episódio", "Assista seu primeiro episódio", 1, 10, false, false);
    add("watch_10_episodes", "anime", "COMMON", "Espectador", "Assista 10 episódios", 10, 25, false, false);
    add("watch_50_episodes", "anime", "UNCOMMON", "Maratonista", "Assista 50 episódios", 50, 75, false, false);
    add("watch_100_episodes", "anime", "UNCOMMON", "Cem Episódios", "Assista 100 episódios", 100, 100, false, false);
    add("watch_500_episodes", "anime", "RARE", "Veterano de Anime", "Assista 500 episódios", 500, 250, false, false);
    add("watch_1000_episodes", "anime", "EPIC", "Lenda de Anime", "Assista 1.000 episódios", 1000, 500, false, false);
    add("complete_1_anime", "anime", "COMMON", "Primeira Temporada", "Conclua 1 anime", 1, 25, false, false);
    add("complete_10_anime", "anime", "UNCOMMON", "Dez Animes", "Conclua 10 animes", 10, 75, false, false);
    add("complete_50_anime", "anime", "RARE", "Mestre Otaku", "Conclua 50 animes", 50, 200, false, false);
    // GENERAL (67)
    add("genre_explorer", "general", "RARE", "Explorador de Gêneros", "Explore 5 gêneros diferentes", 5, 150, false, false);
    add("genre_explorer_complete", "general", "RARE", "Polímata", "Explore 10 gêneros", 10, 300, false, false);
    add("genre_explorer_ultimate", "general", "EPIC", "Conhecedor Universal", "Explore 20 gêneros", 20, 500, false, false);
    add("romance_devotee", "general", "RARE", "Devoto do Romance", "Tenha 15 obras de romance", 15, 150, false, false);
    add("horror_aficionado", "general", "RARE", "Fã de Terror", "Tenha 15 obras de terror", 15, 150, false, false);
    add("isekai_addict", "general", "RARE", "Viajante Isekai", "Tenha 20 obras isekai", 20, 200, false, false);
    add("slice_of_life_zen", "general", "RARE", "Zen do Cotidiano", "Tenha 15 obras Slice of Life", 15, 150, false, false);
    add("week_warrior", "general", "RARE", "Guerreiro Semanal", "Sequência de 7 dias", 7, 200, false, false);
    add("month_master", "general", "EPIC", "Mestre Mensal", "Sequência de 30 dias", 30, 500, false, false);
    add("season_champion", "general", "LEGENDARY", "Campeão da Temporada", "Sequência de 90 dias", 90, 1000, false, false);
    add("yearly_devotee", "general", "MYTHIC", "Devoto Anual", "Sequência de 365 dias", 365, 2500, false, false);
    add("library_collector", "general", "RARE", "Colecionador", "100 obras na biblioteca", 100, 150, false, false);
    add("library_hoarder", "general", "EPIC", "Acumulador", "500 obras na biblioteca", 500, 400, false, false);
    add("library_titan", "general", "EPIC", "Titã da Biblioteca", "1.000 obras na biblioteca", 1000, 800, false, false);
    add("library_god", "general", "LEGENDARY", "Deus da Biblioteca", "5.000 obras na biblioteca", 5000, 1500, false, false);
    add("content_master", "general", "EPIC", "Mestre de Conteúdo", "1.000 capítulos/episódios consumidos", 1000, 500, false, false);
    add("content_god", "general", "LEGENDARY", "Deus de Conteúdo", "5.000 capítulos/episódios consumidos", 5000, 1000, false, false);
    add("content_overlord", "general", "MYTHIC", "Soberano de Conteúdo", "10.000 capítulos/episódios consumidos", 10000, 2000, false, false);
    add("master_achiever", "general", "EPIC", "Mestre das Conquistas", "Desbloqueie 10 conquistas", 10, 500, false, false);
    add("achievement_hunter", "general", "LEGENDARY", "Caçador de Troféus", "Desbloqueie 25 conquistas", 25, 1000, false, false);
    add("achievement_collector", "general", "MYTHIC", "Colecionador de Troféus", "Desbloqueie 50 conquistas", 50, 2000, false, false);
    add("achievement_completionist", "general", "MYTHIC", "Platinador Nox", "Desbloqueie 75 conquistas", 75, 5000, false, false);
    add("balanced_fan", "general", "RARE", "Fã Equilibrado", "50 em cada mídia", 50, 200, false, false);
    add("hybrid_connoisseur", "general", "EPIC", "Conhecedor Híbrido", "500 em cada mídia", 500, 500, false, false);
    add("perfect_balance", "general", "LEGENDARY", "Equilíbrio Perfeito", "1.000 em cada mídia", 1000, 1000, false, false);
    add("trinity_initiate", "general", "RARE", "Iniciado da Trindade", "25 em Mangá, Anime e Novel", 25, 150, false, false);
    add("trinity_master", "general", "EPIC", "Mestre da Trindade", "200 em Mangá, Anime e Novel", 200, 500, false, false);
    add("trinity_legend", "general", "LEGENDARY", "Lenda da Trindade", "1.000 em Mangá, Anime e Novel", 1000, 1500, false, false);
    add("three_realms_collector", "general", "EPIC", "Colecionador dos Três Reinos", "10 obras de cada mídia na biblioteca", 10, 300, false, false);
    add("event_horizon_cartographer", "general", "MYTHIC", "Cartógrafo do Horizonte", "100% de conclusão (min. 3 obras)", 100, 450, false, false);
    add("the_finisher", "general", "RARE", "Finalizador", "50% da biblioteca concluída (min. 10)", 50, 250, false, false);
    add("the_closer", "general", "LEGENDARY", "O Encerrador", "90% da biblioteca concluída (min. 25)", 90, 800, false, false);
    add("anime_novel_hybrid_bronze", "general", "UNCOMMON", "Híbrido Bronze", "25 episódios + capítulos novel", 25, 200, false, false);
    add("anime_novel_hybrid_silver", "general", "RARE", "Híbrido Prata", "100 episódios + capítulos novel", 100, 500, false, false);
    add("anime_novel_hybrid_gold", "general", "EPIC", "Híbrido Ouro", "500 episódios + capítulos novel", 500, 1000, false, false);
    add("cross_media_champion_bronze", "general", "UNCOMMON", "Campeão Multi-Mídia Bronze", "50 no total", 50, 300, false, false);
    add("cross_media_champion_silver", "general", "RARE", "Campeão Multi-Mídia Prata", "500 no total", 500, 800, false, false);
    add("cross_media_champion_gold", "general", "LEGENDARY", "Campeão Multi-Mídia Ouro", "2.000 no total", 2000, 1500, false, false);
    add("night_owl", "general", "UNCOMMON", "Coruja da Madrugada", "Leia entre 02:00 e 04:59", 1, 50, false, false);
    add("early_bird", "general", "UNCOMMON", "Madrugador", "Leia entre 06:00 e 08:59", 1, 50, false, false);
    add("marathon_reader", "general", "UNCOMMON", "Maratonista de Leitura", "Sessão de 120 minutos", 120, 100, false, false);
    add("reading_immersion_bronze", "general", "COMMON", "Imersão Bronze", "60 minutos de leitura", 60, 150, false, false);
    add("reading_immersion_silver", "general", "UNCOMMON", "Imersão Prata", "120 minutos de leitura", 120, 300, false, false);
    add("reading_immersion_gold", "general", "RARE", "Imersão Ouro", "300 minutos de leitura", 300, 500, false, false);
    add("reading_immersion_platinum", "general", "EPIC", "Imersão Platina", "600 minutos de leitura", 600, 1000, false, false);
    add("download_starter", "general", "COMMON", "Offline Inicial", "10 downloads", 10, 25, false, false);
    add("chapter_collector", "general", "UNCOMMON", "Colecionador Offline", "100 downloads", 100, 100, false, false);
    add("trophy_hunter", "general", "RARE", "Caçador de Capítulos", "500 downloads", 500, 300, false, false);
    add("search_user", "general", "UNCOMMON", "Explorador de Busca", "Faça 25 buscas", 25, 50, false, false);
    add("advanced_explorer", "general", "RARE", "Explorador Avançado", "50 explorações", 50, 150, false, false);
    add("filter_master", "general", "UNCOMMON", "Mestre dos Filtros", "Use filtros 20 vezes", 20, 50, false, false);
    add("backup_master", "general", "UNCOMMON", "Mestre do Backup", "Crie 1 backup", 1, 100, false, false);
    add("settings_explorer", "general", "COMMON", "Curioso", "Visite 15 seções de configurações", 15, 25, false, false);
    add("stats_viewer", "general", "COMMON", "Analista", "Veja a vitrine 5 vezes", 5, 25, false, false);
    add("theme_changer", "general", "UNCOMMON", "Estilista Nox", "Altere o tema 10 vezes", 10, 50, false, false);
    for (idx, (xp_req, rar)) in [
        (100, "COMMON"), (500, "COMMON"), (1000, "UNCOMMON"), (2500, "UNCOMMON"),
        (5000, "RARE"), (10000, "RARE"), (25000, "EPIC"), (50000, "EPIC"),
        (100000, "LEGENDARY"), (250000, "MYTHIC"),
    ].into_iter().enumerate() {
        let id = match idx + 1 {
            1 => "rank_up_1", 2 => "rank_up_2", 3 => "rank_up_3", 4 => "rank_up_4", 5 => "rank_up_5",
            6 => "rank_up_6", 7 => "rank_up_7", 8 => "rank_up_8", 9 => "rank_up_9", _ => "rank_up_10",
        };
        let title = match idx + 1 {
            1 => "Rank I", 2 => "Rank II", 3 => "Rank III", 4 => "Rank IV", 5 => "Rank V",
            6 => "Rank VI", 7 => "Rank VII", 8 => "Rank VIII", 9 => "Rank IX", _ => "Rank X",
        };
        add(id, "general", rar, title, "Alcance o XP acumulado necessário", xp_req, 0, false, false);
    }
    add("time_paradox", "general", "RARE", "Paradoxo Temporal", "Abra o app na virada da meia-noite", 1, 150, true, true);
    add("void_broadcast_unlocked", "general", "MYTHIC", "Transmissão do Vazio", "Ative o fundo Void Weeping Red", 1, 999, true, true);
    // SECRET (19)
    add("persistent_clicker", "secret", "RARE", "Curiosidade Persistente", "Clique 10 vezes no cartão de XP", 10, 50, true, true);
    add("secret_hall_unlocked", "secret", "RARE", "Salão Secreto", "Descubra a aba de conquistas secretas", 1, 125, true, true);
    add("secret_crybaby", "secret", "RARE", "Lágrimas de Drama", "Conclua uma obra de drama/tragédia", 1, 100, true, true);
    add("secret_harem_king", "secret", "RARE", "Rei do Harém", "Tenha 20 obras harém", 20, 150, true, true);
    add("secret_isekai_truck", "secret", "RARE", "Caminhão-kun", "Tenha 20 obras isekai", 20, 150, true, true);
    add("secret_chad", "secret", "RARE", "Lenda Viva", "Leia 1.000 capítulos", 1000, 200, true, true);
    add("secret_shonen", "secret", "RARE", "Protagonista Shonen", "Tenha 10 obras shonen", 10, 300, true, true);
    add("secret_deku", "secret", "RARE", "Plus Ultra", "Conclua uma obra de superpoderes", 1, 150, true, true);
    add("secret_eren", "secret", "RARE", "Liberdade", "Conclua uma obra militar", 1, 200, true, true);
    add("secret_lelouch", "secret", "RARE", "Mestre Estrategista", "Conclua uma obra psicológica", 1, 200, true, true);
    add("secret_saitama", "secret", "RARE", "Um Só Soco", "Tenha ao menos 1 mangá, 1 anime e 1 novel", 1, 150, true, true);
    add("secret_jojo", "secret", "RARE", "É Uma Referência?", "Adicione JoJo à sua biblioteca", 1, 200, true, true);
    add("secret_onepiece", "secret", "EPIC", "Rei dos Piratas", "Leia 1.000 capítulos (mangá + novel)", 1000, 500, true, true);
    add("secret_goku", "secret", "EPIC", "Mais de 8.000!", "Alcance 9.000 XP", 9000, 500, true, true);
    add("secret_shadow_monarch", "secret", "MYTHIC", "Monarca das Sombras", "Tenha uma obra Dark Fantasy", 1, 250, true, true);
    add("secret_weeb_awakening", "secret", "EPIC", "Despertar Otaku", "50 obras nas 3 mídias", 50, 200, true, true);
    add("aurora_heart", "secret", "MYTHIC", "Coração de Aurora", "Use o fundo Aurora com sequência ativa", 1, 0, true, true);
    add("lattice_resonance", "secret", "MYTHIC", "Ressonância da Cidadela", "Use o fundo Lattice Citadel", 1, 0, true, true);
    add("crystal_memorial_v1", "secret", "MYTHIC", "Memorial de Cristal", "Homenagem secreta do Project Nox", 1, 999, true, true);
    v
}

pub fn load_profile(db: &AppDb) -> ShowcaseProfile {
    let mut profile = db
        .get_setting("nox_showcase_profile_v1")
        .ok()
        .flatten()
        .and_then(|raw| serde_json::from_str::<ShowcaseProfile>(&raw).ok())
        .unwrap_or_default();
    if let Ok(Some(raw)) = db.get_setting("profile.gamificationEnabled") {
        if let Ok(v) = serde_json::from_str::<bool>(&raw) {
            profile.gamification_enabled = v;
        }
    }
    profile
}

pub fn save_profile(db: &AppDb, mut profile: ShowcaseProfile) -> Result<ShowcaseProfile, String> {
    profile.display_name = profile.display_name.chars().take(40).collect();
    if profile.display_name.trim().is_empty() {
        profile.display_name = "Leitor Nox".into();
    }
    profile.bio = profile.bio.chars().take(120).collect();
    let json = serde_json::to_string(&profile).map_err(|e| e.to_string())?;
    db.set_setting("nox_showcase_profile_v1", &json)?;
    let _ = db.set_setting("profile.gamificationEnabled", &serde_json::to_string(&profile.gamification_enabled).unwrap_or_else(|_| "true".into()));
    let g_state = serde_json::json!({
        "enabled": profile.gamification_enabled,
        "featuredAchievements": profile.featured_achievements,
    });
    let _ = db.set_setting("profile.gamificationState", &g_state.to_string());
    Ok(profile)
}

fn compute_streaks(active_dates: &HashSet<String>) -> (i64, Vec<StreakDayView>) {
    let today = chrono::Local::now().date_naive();
    let mut last_5 = Vec::with_capacity(5);
    for offset in (-4i64..=0).rev() {
        let d = today + chrono::Duration::days(offset);
        let iso = d.format("%Y-%m-%d").to_string();
        let label = d.format("%d/%m").to_string();
        last_5.push(StreakDayView {
            active: active_dates.contains(&iso),
            date: iso,
            label,
        });
    }
    last_5.reverse();

    let mut start = today;
    if !active_dates.contains(&start.format("%Y-%m-%d").to_string()) {
        let yest = today - chrono::Duration::days(1);
        if active_dates.contains(&yest.format("%Y-%m-%d").to_string()) {
            start = yest;
        } else {
            return (0, last_5);
        }
    }
    let mut streak = 0i64;
    let mut cur = start;
    while active_dates.contains(&cur.format("%Y-%m-%d").to_string()) {
        streak += 1;
        cur -= chrono::Duration::days(1);
    }
    (streak, last_5)
}

pub fn build_showcase_snapshot(db: &AppDb) -> Result<ShowcaseSnapshot, String> {
    let profile = load_profile(db);
    let lib = db.list_library_items(None)?;
    let history = db.list_history(None)?;

    let mut manga_lib = 0i64;
    let mut anime_lib = 0i64;
    let mut novel_lib = 0i64;
    let mut manga_done = 0i64;
    let mut anime_done = 0i64;
    let mut novel_done = 0i64;
    let mut manga_read = 0i64;
    let mut anime_read = 0i64;
    let mut novel_read = 0i64;
    let mut has_long_manga = false;
    let mut has_long_novel = false;
    let mut has_jojo = false;

    for it in &lib {
        let done = it.chapters_total > 0 && it.chapters_read >= it.chapters_total;
        if it.title.to_ascii_lowercase().contains("jojo") {
            has_jojo = true;
        }
        match it.content_type.as_str() {
            "anime" => {
                anime_lib += 1;
                if done { anime_done += 1; }
                anime_read += it.chapters_read;
            }
            "novel" => {
                novel_lib += 1;
                if done { novel_done += 1; }
                novel_read += it.chapters_read;
                if it.chapters_read >= 50 || it.chapters_total >= 100 { has_long_novel = true; }
            }
            _ => {
                manga_lib += 1;
                if done { manga_done += 1; }
                manga_read += it.chapters_read;
                if it.chapters_read >= 100 || it.chapters_total >= 200 { has_long_manga = true; }
            }
        }
    }

    let mut active_dates = HashSet::new();
    let mut distinct_manga_hist = HashSet::new();
    let mut distinct_anime_hist = HashSet::new();
    let mut distinct_novel_hist = HashSet::new();
    for h in &history {
        if h.read_at.len() >= 10 {
            active_dates.insert(h.read_at[..10].to_string());
        }
        match h.content_type.as_str() {
            "anime" => { distinct_anime_hist.insert(format!("{}::{}", h.manga_url, h.chapter_url)); }
            "novel" => { distinct_novel_hist.insert(format!("{}::{}", h.manga_url, h.chapter_url)); }
            _ => { distinct_manga_hist.insert(format!("{}::{}", h.manga_url, h.chapter_url)); }
        }
    }
    manga_read = manga_read.max(distinct_manga_hist.len() as i64);
    anime_read = anime_read.max(distinct_anime_hist.len() as i64);
    novel_read = novel_read.max(distinct_novel_hist.len() as i64);

    let (current_streak, last_5_days) = compute_streaks(&active_dates);
    let stored_longest = db
        .get_setting("nox_gamification_longest_streak")
        .ok()
        .flatten()
        .and_then(|s| s.parse::<i64>().ok())
        .unwrap_or(0);
    let longest_streak = stored_longest.max(current_streak);
    if longest_streak > stored_longest {
        let _ = db.set_setting("nox_gamification_longest_streak", &longest_streak.to_string());
    }

    let lib_total = (manga_lib + anime_lib + novel_lib) as i64;
    let done_total = manga_done + anime_done + novel_done;
    let total_content = manga_read + anime_read + novel_read;
    let min_all = manga_read.min(anime_read).min(novel_read);
    let min_lib_all = manga_lib.min(anime_lib).min(novel_lib);
    let base_xp = total_content * XP_PER_CHAPTER;
    let completion_pct = if lib_total > 0 { (done_total * 100) / lib_total } else { 0 };

    let bg_style = db
        .get_setting("ui.backgroundStyle")
        .ok()
        .flatten()
        .unwrap_or_default()
        .trim_matches('"')
        .to_string();
    let unlocked_events: HashSet<String> = db
        .get_setting("nox_gamification_events_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default()
        .into_iter()
        .collect();

    let defs = ach_catalog();
    let mut raw_progress: Vec<(&AchDef, i64)> = defs
        .iter()
        .map(|d| {
            let p = match d.id {
                "first_chapter" | "read_10_chapters" | "read_50_chapters" | "read_100_chapters" | "read_500_chapters" | "read_1000_chapters" | "secret_chad" => manga_read,
                "complete_1_manga" | "complete_10_manga" | "complete_50_manga" => manga_done,
                "read_long_manga" => if has_long_manga { 1 } else { 0 },
                "first_novel_chapter" | "read_10_novel_chapters" | "read_50_novel_chapters" | "read_100_novel_chapters" | "read_500_novel_chapters" | "read_1000_novel_chapters" => novel_read,
                "complete_1_novel" | "complete_10_novel" | "complete_50_novel" => novel_done,
                "read_long_novel" => if has_long_novel { 1 } else { 0 },
                "first_episode" | "watch_10_episodes" | "watch_50_episodes" | "watch_100_episodes" | "watch_500_episodes" | "watch_1000_episodes" => anime_read,
                "complete_1_anime" | "complete_10_anime" | "complete_50_anime" => anime_done,
                "week_warrior" | "month_master" | "season_champion" | "yearly_devotee" => longest_streak,
                "library_collector" | "library_hoarder" | "library_titan" | "library_god" => lib_total,
                "content_master" | "content_god" | "content_overlord" | "cross_media_champion_bronze" | "cross_media_champion_silver" | "cross_media_champion_gold" => total_content,
                "balanced_fan" | "hybrid_connoisseur" | "perfect_balance" | "trinity_initiate" | "trinity_master" | "trinity_legend" => min_all,
                "three_realms_collector" => min_lib_all,
                "the_finisher" => if lib_total >= 10 { completion_pct } else { 0 },
                "the_closer" => if lib_total >= 25 { completion_pct } else { 0 },
                "event_horizon_cartographer" => if lib_total >= 3 { completion_pct } else { 0 },
                "anime_novel_hybrid_bronze" | "anime_novel_hybrid_silver" | "anime_novel_hybrid_gold" => anime_read + novel_read,
                "secret_saitama" => if manga_lib >= 1 && anime_lib >= 1 && novel_lib >= 1 { 1 } else { 0 },
                "secret_jojo" => if has_jojo { 1 } else { 0 },
                "secret_onepiece" => manga_read + novel_read,
                "secret_weeb_awakening" => if lib_total >= 50 && manga_lib > 0 && anime_lib > 0 && novel_lib > 0 { 50 } else { 0 },
                "aurora_heart" => if bg_style == "AURORA_AMBIENT" && current_streak >= 1 { 1 } else { 0 },
                "lattice_resonance" => if bg_style == "PNG_LATTICE_CITADEL" { 1 } else { 0 },
                "void_broadcast_unlocked" => if bg_style == "VOID_WEEPING_RED" { 1 } else { 0 },
                other => if unlocked_events.contains(other) { d.target } else { 0 },
            };
            (d, p.min(d.target))
        })
        .collect();

    // Two cascading passes for achievement XP & meta/rank achievements
    let mut bonus_xp = 0i64;
    let mut unlocked_ids = HashSet::new();
    for _ in 0..2 {
        bonus_xp = 0;
        unlocked_ids.clear();
        for (d, p) in &raw_progress {
            if *p >= d.target {
                bonus_xp += d.xp;
                unlocked_ids.insert(d.id);
            }
        }
        let total_xp_now = base_xp + bonus_xp;
        let unlocked_count_now = unlocked_ids.len() as i64;
        for (d, p) in &mut raw_progress {
            if d.id.starts_with("rank_up_") || d.id == "secret_goku" {
                *p = total_xp_now.min(d.target);
            } else if matches!(d.id, "master_achiever" | "achievement_hunter" | "achievement_collector" | "achievement_completionist") {
                *p = unlocked_count_now.min(d.target);
            }
        }
    }

    let total_xp = base_xp + bonus_xp;
    let level = level_from_total_xp(total_xp);
    let current_level_xp = current_level_progress_xp(total_xp, level);
    let next_level_xp = xp_for_level(level + 1);
    let achievements: Vec<AchievementView> = raw_progress
        .into_iter()
        .map(|(d, p)| {
            let unlocked = p >= d.target;
            AchievementView {
                id: d.id.into(),
                category: d.cat.into(),
                rarity: d.rarity.into(),
                title: d.title.into(),
                description: d.desc.into(),
                progress: p,
                target: d.target,
                xp_reward: d.xp,
                unlocked,
                is_secret: d.secret,
                is_hidden: d.hidden && !unlocked,
            }
        })
        .collect();
    let unlocked_count = achievements.iter().filter(|a| a.unlocked).count() as i64;
    let total_achievements = achievements.len() as i64;

    Ok(ShowcaseSnapshot {
        profile,
        level,
        rank: rank_name(level).into(),
        total_xp,
        current_level_xp,
        next_level_xp,
        current_streak,
        longest_streak,
        last_5_days,
        stats: ShowcaseStats {
            library_total: lib_total,
            completed_total: done_total,
            chapters_read: manga_read,
            episodes_watched: anime_read,
            novel_chapters_read: novel_read,
            manga_library: manga_lib,
            anime_library: anime_lib,
            novel_library: novel_lib,
            manga_completed: manga_done,
            anime_completed: anime_done,
            novel_completed: novel_done,
            unlocked_count,
            total_achievements,
        },
        achievements,
    })
}

pub fn load_unlocked_at(db: &AppDb) -> std::collections::BTreeMap<String, i64> {
    db.get_setting("nox_gamification_unlocked_at_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn save_unlocked_at(db: &AppDb, map: &std::collections::BTreeMap<String, i64>) -> Result<(), String> {
    let json = serde_json::to_string(map).map_err(|e| e.to_string())?;
    db.set_setting("nox_gamification_unlocked_at_v1", &json)
}

pub fn evaluate_and_collect_new_unlocks(
    db: &AppDb,
    suppress_popup: bool,
) -> Result<Vec<AchievementView>, String> {
    let snap = build_showcase_snapshot(db)?;
    let now_ms = chrono::Utc::now().timestamp_millis();
    let mut unlocked_at = load_unlocked_at(db);
    let mut notified: HashSet<String> = db
        .get_setting("nox_gamification_notified_ids_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default()
        .into_iter()
        .collect();
    let mut newly_unlocked = Vec::new();
    let mut unlocked_dirty = false;
    let mut notified_dirty = false;
    for a in snap.achievements {
        if !a.unlocked {
            continue;
        }
        if !unlocked_at.contains_key(&a.id) {
            unlocked_at.insert(a.id.clone(), now_ms);
            unlocked_dirty = true;
        }
        if !notified.contains(&a.id) {
            notified.insert(a.id.clone());
            notified_dirty = true;
            if !suppress_popup {
                newly_unlocked.push(a);
            }
        }
    }
    if unlocked_dirty {
        save_unlocked_at(db, &unlocked_at)?;
    }
    if notified_dirty {
        let mut list: Vec<String> = notified.into_iter().collect();
        list.sort();
        let json = serde_json::to_string(&list).map_err(|e| e.to_string())?;
        db.set_setting("nox_gamification_notified_ids_v1", &json)?;
    }
    Ok(newly_unlocked)
}

/// Merges achievement unlock timestamps received from Nox Sync (keeping the earliest timestamp)
/// and suppresses replay pop-ups so importing a peer profile never spams dozens of notifications.
pub fn mark_synced_achievements_notified(
    db: &AppDb,
    remote_unlocked_at: &std::collections::BTreeMap<String, i64>,
) -> Result<(), String> {
    if remote_unlocked_at.is_empty() {
        return Ok(());
    }
    let mut unlocked_at = load_unlocked_at(db);
    let mut notified: HashSet<String> = db
        .get_setting("nox_gamification_notified_ids_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .unwrap_or_default()
        .into_iter()
        .collect();
    let mut events: Vec<String> = db
        .get_setting("nox_gamification_events_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    let mut ev_set: HashSet<String> = events.iter().cloned().collect();
    for (ach_id, ts) in remote_unlocked_at {
        unlocked_at
            .entry(ach_id.clone())
            .and_modify(|cur| *cur = (*cur).min(*ts))
            .or_insert(*ts);
        notified.insert(ach_id.clone());
        if ev_set.insert(ach_id.clone()) {
            events.push(ach_id.clone());
        }
    }
    save_unlocked_at(db, &unlocked_at)?;
    let mut list: Vec<String> = notified.into_iter().collect();
    list.sort();
    db.set_setting("nox_gamification_notified_ids_v1", &serde_json::to_string(&list).map_err(|e| e.to_string())?)?;
    db.set_setting("nox_gamification_events_v1", &serde_json::to_string(&events).map_err(|e| e.to_string())?)?;
    Ok(())
}

pub fn record_event(db: &AppDb, event_id: &str) -> Result<(), String> {
    let mut events: Vec<String> = db
        .get_setting("nox_gamification_events_v1")
        .ok()
        .flatten()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    if !events.iter().any(|e| e == event_id) {
        events.push(event_id.to_string());
        let json = serde_json::to_string(&events).map_err(|e| e.to_string())?;
        db.set_setting("nox_gamification_events_v1", &json)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::db::LibraryItemDto;
    use std::collections::BTreeMap;
    use tempfile::TempDir;

    fn sample_manga_item(chapters_read: i64, chapters_total: i64) -> LibraryItemDto {
        LibraryItemDto {
            stable_id: "manga:src1:work1".into(),
            content_type: "manga".into(),
            source_id: 1,
            url: "https://example.com/manga/work1".into(),
            title: "Obra Teste".into(),
            author: None,
            cover_url: None,
            original_cover_url: None,
            category: "Default".into(),
            favorite: true,
            chapters_read,
            chapters_total,
            updated_at: "2026-01-01T00:00:00Z".into(),
        }
    }

    #[test]
    fn evaluate_and_collect_new_unlocks_emits_once_without_duplicate_xp_or_popup() {
        let tmp = TempDir::new().unwrap();
        let db = AppDb::open(&tmp.path().join("profile_eval.db")).unwrap();
        db.upsert_library_item(&sample_manga_item(1, 10)).unwrap();

        let snap_before = build_showcase_snapshot(&db).unwrap();
        assert_eq!(snap_before.stats.unlocked_count, 1);
        assert_eq!(snap_before.total_xp, XP_PER_CHAPTER + 10);

        let first = evaluate_and_collect_new_unlocks(&db, false).unwrap();
        assert_eq!(first.len(), 1);
        assert_eq!(first[0].id, "first_chapter");
        assert_eq!(first[0].xp_reward, 10);

        let unlocked_at_1 = load_unlocked_at(&db);
        let first_ts = *unlocked_at_1
            .get("first_chapter")
            .expect("first_chapter timestamp must be persisted");
        let snap_after_first = build_showcase_snapshot(&db).unwrap();
        assert_eq!(snap_after_first.stats.unlocked_count, 1);
        assert_eq!(snap_after_first.total_xp, snap_before.total_xp);

        let notified_after_first: Vec<String> = serde_json::from_str(
            &db.get_setting("nox_gamification_notified_ids_v1")
                .unwrap()
                .unwrap(),
        )
        .unwrap();
        assert_eq!(notified_after_first, vec!["first_chapter".to_string()]);

        // Segunda avaliação imediata não pode duplicar XP, alterar timestamp nem re-emitir pop-up.
        let second = evaluate_and_collect_new_unlocks(&db, false).unwrap();
        assert!(second.is_empty());
        let unlocked_at_2 = load_unlocked_at(&db);
        assert_eq!(unlocked_at_2.get("first_chapter"), Some(&first_ts));
        let snap_after_second = build_showcase_snapshot(&db).unwrap();
        assert_eq!(snap_after_second.stats.unlocked_count, 1);
        assert_eq!(snap_after_second.total_xp, snap_after_first.total_xp);
    }

    #[test]
    fn mark_synced_achievements_notified_preserves_min_timestamp_and_silences_popups() {
        let tmp = TempDir::new().unwrap();
        let db = AppDb::open(&tmp.path().join("profile_sync.db")).unwrap();
        db.upsert_library_item(&sample_manga_item(1, 10)).unwrap();

        let mut local = BTreeMap::new();
        local.insert("first_chapter".to_string(), 2_000_000_000_000i64);
        local.insert("stats_viewer".to_string(), 1_500_000_000_000i64);
        save_unlocked_at(&db, &local).unwrap();

        // Chamada vazia deve ser no-op.
        mark_synced_achievements_notified(&db, &BTreeMap::new()).unwrap();
        assert_eq!(load_unlocked_at(&db), local);

        // Total de XP com first_chapter (10 base + 10) + stats_viewer (25) + settings_explorer (25) = 70 (< 100),
        // evitando cascata de rank_up_* e garantindo ausência total de pop-ups após o sync.
        let mut remote = BTreeMap::new();
        remote.insert("first_chapter".to_string(), 1_700_000_000_000i64);
        remote.insert("stats_viewer".to_string(), 1_800_000_000_000i64);
        remote.insert("settings_explorer".to_string(), 1_600_000_000_000i64);
        mark_synced_achievements_notified(&db, &remote).unwrap();

        let merged = load_unlocked_at(&db);
        assert_eq!(merged.get("first_chapter"), Some(&1_700_000_000_000));
        assert_eq!(merged.get("stats_viewer"), Some(&1_500_000_000_000));
        assert_eq!(merged.get("settings_explorer"), Some(&1_600_000_000_000));

        let snap = build_showcase_snapshot(&db).unwrap();
        assert_eq!(snap.stats.unlocked_count, 3);
        assert_eq!(snap.total_xp, 70);

        let notified: Vec<String> = serde_json::from_str(
            &db.get_setting("nox_gamification_notified_ids_v1")
                .unwrap()
                .unwrap(),
        )
        .unwrap();
        assert_eq!(
            notified,
            vec![
                "first_chapter".to_string(),
                "settings_explorer".to_string(),
                "stats_viewer".to_string(),
            ]
        );

        let popups = evaluate_and_collect_new_unlocks(&db, false).unwrap();
        assert!(popups.is_empty());
        assert_eq!(load_unlocked_at(&db), merged);
    }
}
