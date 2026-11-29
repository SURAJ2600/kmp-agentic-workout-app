// Stable ids for E2E tests (Maestro): Android sets them with Modifier.testTag(...), iOS with
// .accessibilityIdentifier(...). One list for both apps, so a flow can use the same id on each platform.
package app.yeahbuddy.testing

import app.yeahbuddy.model.companion.CompanionRules
import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.rules.BalanceRow

object TestIds {
    const val TAB_TODAY = "tab_today"
    const val TAB_WORKOUTS = "tab_workouts"
    const val TAB_COMPANION = "tab_companion"
    const val TAB_PROFILE = "tab_profile"
    const val TODAY_SERVER_STATUS = "today_server_status"
    const val TODAY_SERVER_VERSION = "today_server_version"
    const val TODAY_REFRESH = "today_refresh"

    // Welcome (s-welcome-1…3)
    const val WELCOME_PAGER = "welcome_pager"
    const val WELCOME_SKIP = "welcome_skip"
    const val WELCOME_NEXT = "welcome_next"
    const val WELCOME_GET_STARTED = "welcome_get_started"
    const val WELCOME_HAVE_ACCOUNT = "welcome_have_account"

    // Save-your-progress sheet (s-save-progress)
    const val SAVE_PROGRESS_SHEET = "save_progress_sheet"
    const val SAVE_PROGRESS_APPLE = "save_progress_apple"
    const val SAVE_PROGRESS_GOOGLE = "save_progress_google"
    const val SAVE_PROGRESS_EMAIL = "save_progress_email"
    const val SAVE_PROGRESS_NOT_NOW = "save_progress_not_now"

    // Create account (s-create-account) and Sign in (s-sign-in)
    const val AUTH_APPLE = "auth_apple"
    const val AUTH_GOOGLE = "auth_google"
    const val AUTH_EMAIL = "auth_email"
    const val AUTH_PASSWORD = "auth_password"
    const val AUTH_CREATE_ACCOUNT = "auth_create_account"
    const val AUTH_SIGN_IN = "auth_sign_in"
    const val AUTH_MESSAGE = "auth_message"
    const val AUTH_SWITCH_CONFIRM = "auth_switch_confirm"
    const val AUTH_SWITCH_CANCEL = "auth_switch_cancel"

    // "One last step" consent screen (after every new account; SessionState.NeedsConsent)
    const val CONSENT_SCREEN = "consent_screen"
    const val CONSENT_AGE_CHECK = "consent_age_check"
    const val CONSENT_TERMS_CHECK = "consent_terms_check"
    const val CONSENT_MARKETING_CHECK = "consent_marketing_check"
    const val CONSENT_CONTINUE = "consent_continue"

    // "Please sign in again" (SessionState.NeedsSignIn)
    const val SIGN_IN_AGAIN_SCREEN = "sign_in_again_screen"
    const val SIGN_IN_AGAIN_SIGN_IN = "sign_in_again_sign_in"
    const val SIGN_IN_AGAIN_START_OVER = "sign_in_again_start_over"

    // Dev-only "Emulator account" dialog (fake Google/Apple on the Auth emulator)
    const val EMULATOR_ACCOUNT_EMAIL = "emulator_account_email"
    const val EMULATOR_ACCOUNT_CONTINUE = "emulator_account_continue"

    // Profile › Account section (partial s-account)
    const val ACCOUNT_SIGNED_IN_AS = "account_signed_in_as"
    const val ACCOUNT_PROVIDER = "account_provider"
    const val ACCOUNT_UID = "account_uid"
    const val ACCOUNT_SAVE_PROGRESS = "account_save_progress"
    const val ACCOUNT_SIGN_OUT = "account_sign_out"
    const val SIGN_OUT_CONFIRM = "sign_out_confirm"

    // M06: sign-out with workouts not backed up (D1), the ownership sheet (D2/D3), "Last backed up" (G6)
    const val SIGN_OUT_UNSYNCED_DIALOG = "sign_out_unsynced_dialog"
    const val SIGN_OUT_RETRY_BACKUP = "sign_out_retry_backup"
    const val SIGN_OUT_DELETE = "sign_out_delete"
    const val SIGN_OUT_CANCEL = "sign_out_cancel"
    const val SIGN_OUT_PROGRESS = "sign_out_progress"
    const val SIGN_OUT_WORKOUT_DIALOG = "sign_out_workout_dialog" // "You have a workout in progress."
    const val SIGN_OUT_FINISH_WORKOUT = "sign_out_finish_workout" // [Finish and sign out]
    const val OWNERSHIP_SHEET = "ownership_sheet"
    const val OWNERSHIP_ADD_TO_ACCOUNT = "ownership_add_to_account"
    const val OWNERSHIP_DELETE_LOCAL = "ownership_delete_local"
    const val OWNERSHIP_SIGN_IN_PREVIOUS = "ownership_sign_in_previous"
    const val ACCOUNT_LAST_BACKUP = "account_last_backup"

    // Exercises grid (s-exercises) and detail (s-exercise-detail)
    const val EXERCISES_SCREEN = "exercises_screen"
    const val EXERCISES_SEARCH = "exercises_search"
    const val EXERCISES_FILTERS = "exercises_filters"
    const val EXERCISES_CHIPS = "exercises_chips"
    const val EXERCISES_FILTER_SHEET = "exercises_filter_sheet"
    const val EXERCISES_CLEAR_FILTERS = "exercises_clear_filters"
    const val EXERCISES_COUNT = "exercises_count"
    const val EXERCISES_GRID = "exercises_grid"
    const val EXERCISE_CARD = "exercise_card"
    const val EXERCISES_EMPTY = "exercises_empty"
    const val EXERCISES_NO_RESULTS = "exercises_no_results"
    const val EXERCISES_OFFLINE = "exercises_offline"
    const val EXERCISE_DETAIL = "exercise_detail"
    const val EXERCISE_DETAIL_NAME = "exercise_detail_name"
    const val EXERCISE_DETAIL_IMAGES = "exercise_detail_images"
    const val EXERCISE_DETAIL_STEPS = "exercise_detail_steps"

    // Workout (M05): Workouts tab, programs, session, rest, finish, summary (s-programs … s-summary)
    const val TODAY_START_WORKOUT = "today_start_workout"
    const val WORKOUTS_PROGRAMS = "workouts_programs"
    const val WORKOUTS_EXERCISES = "workouts_exercises"
    const val WORKOUTS_ADD = "workouts_add"
    const val PROGRAMS_LIST = "programs_list"
    const val PROGRAMS_EMPTY = "programs_empty"
    const val PROGRAM_CARD = "program_card"
    const val PROGRAM_DETAIL = "program_detail"
    const val PROGRAM_VARIANT = "program_variant"
    const val PROGRAM_START = "program_start"
    const val ALREADY_ACTIVE_RESUME = "already_active_resume"
    const val ALREADY_ACTIVE_DISCARD = "already_active_discard"
    const val SESSION_SCREEN = "session_screen"
    const val SESSION_COLLAPSE = "session_collapse"
    const val SESSION_CLOCK = "session_clock"
    const val SESSION_FINISH = "session_finish"
    const val SESSION_COURSE = "session_course"
    const val SESSION_EXERCISE_NAME = "session_exercise_name"
    const val SESSION_HINT = "session_hint"
    const val SESSION_WEIGHT_MINUS = "session_weight_minus"
    const val SESSION_WEIGHT_VALUE = "session_weight_value"
    const val SESSION_WEIGHT_PLUS = "session_weight_plus"
    const val SESSION_REPS_MINUS = "session_reps_minus"
    const val SESSION_REPS_VALUE = "session_reps_value"
    const val SESSION_REPS_PLUS = "session_reps_plus"
    const val SESSION_DURATION_MINUS = "session_duration_minus"
    const val SESSION_DURATION_VALUE = "session_duration_value"
    const val SESSION_DURATION_PLUS = "session_duration_plus"
    const val SESSION_KEYPAD_FIELD = "session_keypad_field"
    const val SESSION_KEYPAD_DONE = "session_keypad_done"
    const val SESSION_REMOVE_SET_CONFIRM = "session_remove_set_confirm"
    const val SESSION_SET_ROW = "session_set_row"
    const val SESSION_SET_CHECK = "session_set_check"
    const val SESSION_COMPLETE_SET = "session_complete_set"
    const val SESSION_ADD_SET = "session_add_set"
    const val SESSION_ADD_EXERCISE = "session_add_exercise"
    const val SESSION_SWAP = "session_swap"
    const val ADD_SWAP_SHEET = "add_swap_sheet"
    const val ADD_SWAP_TAB_SWAP = "add_swap_tab_swap"
    const val ADD_SWAP_TAB_ADD = "add_swap_tab_add"
    const val ADD_SWAP_SEARCH = "add_swap_search"
    const val ADD_SWAP_RESULT = "add_swap_result"
    const val REST_PANEL = "rest_panel"
    const val REST_REMAINING = "rest_remaining"
    const val REST_MINUS = "rest_minus"
    const val REST_PLUS = "rest_plus"
    const val REST_SKIP = "rest_skip"
    const val REST_NEXT = "rest_next"
    const val MINI_BAR = "mini_bar"
    const val MINI_BAR_SKIP = "mini_bar_skip"
    const val MINI_BAR_EXPAND = "mini_bar_expand"
    const val HOST_NOTICE_OK = "host_notice_ok"
    const val PR_CELEBRATION = "pr_celebration"
    const val FINISH_SHEET = "finish_sheet"
    const val FINISH_CONFIRM = "finish_confirm"
    const val FINISH_KEEP_GOING = "finish_keep_going"
    const val FINISH_DISCARD = "finish_discard"
    const val DISCARD_CONFIRM = "discard_confirm"
    const val SUMMARY_SCREEN = "summary_screen"
    const val SUMMARY_PR = "summary_pr"
    const val SUMMARY_VOLUME = "summary_volume"
    const val SUMMARY_CALORIES = "summary_calories"
    const val SUMMARY_DONE = "summary_done"
    const val NOTIF_PROMPT = "notif_prompt"
    const val NOTIF_PROMPT_ALLOW = "notif_prompt_allow"
    const val NOTIF_PROMPT_NOT_NOW = "notif_prompt_not_now"
    const val EXERCISE_DETAIL_HISTORY = "exercise_detail_history"
    const val EXERCISE_DETAIL_ADD = "exercise_detail_add"

    // M04: onboarding (s-goal … s-body-stats), health consent (s-consent), Profile (s-profile, s-account, s-privacy)
    const val ONBOARDING_SCREEN = "onboarding_screen"
    const val ONBOARDING_BACK = "onboarding_back"
    const val ONBOARDING_SKIP = "onboarding_skip"
    const val ONBOARDING_CONTINUE = "onboarding_continue"
    const val ONBOARDING_OPTION = "onboarding_option"
    const val ONBOARDING_DAYS_STEPPER = "onboarding_days_stepper"
    const val ONBOARDING_DAY_TOGGLE = "onboarding_day_toggle"
    const val ONBOARDING_LENGTH_CHIP = "onboarding_length_chip"
    const val ONBOARDING_BODY_MAP = "onboarding_body_map"
    const val ONBOARDING_BODY_MAP_FLIP = "onboarding_body_map_flip"
    const val ONBOARDING_BODY_MAP_VIEW = "onboarding_body_map_view"
    const val ONBOARDING_INJURY_CHIP = "onboarding_injury_chip"
    const val ONBOARDING_INJURY_NOTE = "onboarding_injury_note"
    const val ONBOARDING_HEIGHT = "onboarding_height"
    const val ONBOARDING_WEIGHT = "onboarding_weight"
    const val ONBOARDING_AGE = "onboarding_age"
    const val ONBOARDING_SEX = "onboarding_sex"
    const val HEALTH_CONSENT_SCREEN = "health_consent_screen"
    const val HEALTH_CONSENT_AGE_CHECK = "health_consent_age_check"
    const val HEALTH_CONSENT_AGREE = "health_consent_agree"
    const val HEALTH_CONSENT_NOT_NOW = "health_consent_not_now"
    const val PROFILE_SCREEN = "profile_screen"
    const val PROFILE_ACCOUNT_ROW = "profile_account_row"
    const val PROFILE_TRAINING_ROW = "profile_training_row"
    const val PROFILE_PRIVACY_ROW = "profile_privacy_row"

    /** M10 follow-up: Profile → Coach (opens "Edit companion"). */
    const val PROFILE_COACH_ROW = "profile_coach_row"

    const val ACCOUNT_UNITS = "account_units"
    const val ACCOUNT_APPEARANCE = "account_appearance"
    const val ACCOUNT_BODY_STATS = "account_body_stats"
    const val TRAINING_SAVE = "training_save"
    const val PRIVACY_HEALTH_SWITCH = "privacy_health_switch"
    const val PRIVACY_WITHDRAW_CONFIRM = "privacy_withdraw_confirm"

    // M07: Today dashboard (s-today), History list + detail (s-history-detail), muscle map (s-muscle-map)
    const val TODAY_SCREEN = "today_screen"
    const val TODAY_WEEK_SESSIONS = "today_week_sessions"
    const val TODAY_WEEK_VOLUME = "today_week_volume"
    const val TODAY_WEEK_CALORIES = "today_week_calories"
    const val TODAY_WEEK_STREAK = "today_week_streak"
    const val TODAY_CARD_START = "today_card_start"

    /** One per balance row: [TODAY_MUSCLE_ROW] + "_" + the row in lower case ("today_muscle_row_push"). */
    const val TODAY_MUSCLE_ROW = "today_muscle_row"
    const val TODAY_HISTORY_ROW = "today_history_row"
    const val TODAY_SEE_ALL = "today_see_all"
    const val HISTORY_LIST = "history_list"
    const val HISTORY_ROW = "history_row"
    const val HISTORY_DETAIL_REPEAT = "history_detail_repeat"
    const val HISTORY_DETAIL_MENU = "history_detail_menu"
    const val HISTORY_DETAIL_DELETE = "history_detail_delete"
    const val HISTORY_DELETE_CONFIRM = "history_delete_confirm"
    const val MUSCLE_MAP_PERIOD = "muscle_map_period"
    const val MUSCLE_MAP_OPEN = "muscle_map_open"

    // M10: companion setup (s-companion-setup), chat (s-chat), plan card, report sheet, AI summary line
    const val COMPANION_SCREEN = "companion_screen"
    const val COMPANION_CONSENT_GATE = "companion_consent_gate"
    const val COMPANION_CONSENT_REVIEW = "companion_consent_review"
    const val COMPANION_SETUP_SCREEN = "companion_setup_screen"
    const val COMPANION_NAME = "companion_name"

    /** One per face: [COMPANION_FACE] + "_" + its index in CompanionRules.ALLOWED_FACES ("companion_face_0"). */
    const val COMPANION_FACE = "companion_face"

    /** One per persona: [COMPANION_PERSONA] + "_" + the preset key ("companion_persona_coach"). */
    const val COMPANION_PERSONA = "companion_persona"
    const val COMPANION_PREVIEW = "companion_preview"
    const val COMPANION_SAVE = "companion_save"
    const val CHAT_SCREEN = "chat_screen"
    const val CHAT_INPUT = "chat_input"
    const val CHAT_SEND = "chat_send"

    /** One per suggestion chip: [CHAT_SUGGESTION] + "_" + its index ("chat_suggestion_0"). */
    const val CHAT_SUGGESTION = "chat_suggestion"
    const val CHAT_MESSAGE_USER = "chat_message_user"
    const val CHAT_MESSAGE_ASSISTANT = "chat_message_assistant"
    const val CHAT_TYPING = "chat_typing"
    const val CHAT_BANNER = "chat_banner"
    const val CHAT_RETRY = "chat_retry"
    const val CHAT_MENU = "chat_menu"
    const val CHAT_EDIT_COMPANION = "chat_edit_companion"
    const val PLAN_CARD = "plan_card"
    const val PLAN_CARD_TITLE = "plan_card_title"
    const val PLAN_CARD_EXERCISE = "plan_card_exercise"
    const val PLAN_CARD_START = "plan_card_start"
    const val PLAN_CARD_DISMISS = "plan_card_dismiss"
    const val REPORT_SHEET = "report_sheet"

    /** One per reason: [REPORT_REASON] + "_" + the ReportReason value ("report_reason_not_helpful"). */
    const val REPORT_REASON = "report_reason"
    const val REPORT_COMMENT = "report_comment"
    const val REPORT_SEND = "report_send"
    const val SUMMARY_AI_LINE = "summary_ai_line"

    // M11: Profile → Memory viewer (s-memory), edit sheet, delete-all dialog, chat memory chip
    const val PROFILE_MEMORY_ROW = "profile_memory_row"
    const val MEMORY_SCREEN = "memory_screen"
    const val MEMORY_INTRO = "memory_intro"

    /** One per group: [MEMORY_GROUP] + "_" + the MemoryCategory value ("memory_group_injury"). */
    const val MEMORY_GROUP = "memory_group"
    const val MEMORY_ITEM = "memory_item"
    const val MEMORY_ITEM_EDIT = "memory_item_edit"
    const val MEMORY_ITEM_DELETE = "memory_item_delete"
    const val MEMORY_EMPTY = "memory_empty"
    const val MEMORY_CONSENT_GATE = "memory_consent_gate"
    const val MEMORY_CONSENT_REVIEW = "memory_consent_review"
    const val MEMORY_OFFLINE = "memory_offline"
    const val MEMORY_RETRY = "memory_retry"
    const val MEMORY_CLEAR_ALL = "memory_clear_all"
    const val MEMORY_CLEAR_CONFIRM = "memory_clear_confirm"
    const val MEMORY_CLEAR_CANCEL = "memory_clear_cancel"
    const val MEMORY_EDIT_SHEET = "memory_edit_sheet"
    const val MEMORY_EDIT_TEXT = "memory_edit_text"

    /** One per category: [MEMORY_EDIT_CATEGORY] + "_" + the MemoryCategory value ("memory_edit_category_diet"). */
    const val MEMORY_EDIT_CATEGORY = "memory_edit_category"
    const val MEMORY_EDIT_SAVE = "memory_edit_save"
    const val MEMORY_EDIT_DELETE = "memory_edit_delete"
    const val CHAT_MEMORY_CHIP = "chat_memory_chip"
    const val CHAT_MEMORY_UNDO = "chat_memory_undo"

    // M17: Privacy & data (s-privacy), delete account, welcome notice, companion reset (s-companion-settings)
    const val PRIVACY_ANALYTICS_SWITCH = "privacy_analytics_switch"
    const val PRIVACY_AD_SWITCH = "privacy_ad_switch"
    const val PRIVACY_MARKETING_SWITCH = "privacy_marketing_switch"
    const val PRIVACY_EXPORT_ROW = "privacy_export_row"
    const val PRIVACY_EXPORT_STATUS = "privacy_export_status"
    const val PRIVACY_DELETE_ROW = "privacy_delete_row"
    const val PRIVACY_DELETE_CONFIRM = "privacy_delete_confirm"
    const val PRIVACY_DELETE_CANCEL = "privacy_delete_cancel"
    const val WELCOME_NOTICE = "welcome_notice"
    const val COMPANION_RESET_ROW = "companion_reset_row"
    const val COMPANION_RESET_KEEP_MEMORY = "companion_reset_keep_memory"
    const val COMPANION_RESET_DELETE_MEMORY = "companion_reset_delete_memory"

    /** Coach style keys seeded by V015 (companion.persona_presets, in list order), for [companionPersona] ids. */
    val SEEDED_PERSONA_KEYS = listOf("friend", "motivator", "coach", "drill_sergeant", "teacher")
    private const val SUGGESTION_COUNT = 3

    fun companionFace(index: Int): String = "${COMPANION_FACE}_$index"

    fun companionPersona(key: String): String = "${COMPANION_PERSONA}_$key"

    fun chatSuggestion(index: Int): String = "${CHAT_SUGGESTION}_$index"

    fun reportReason(reason: String): String = "${REPORT_REASON}_$reason"

    fun memoryGroup(category: String): String = "${MEMORY_GROUP}_$category"

    fun memoryEditCategory(category: String): String = "${MEMORY_EDIT_CATEGORY}_$category"

    /** The id of one Today balance row, e.g. "today_muscle_row_pull". */
    fun todayMuscleRow(row: BalanceRow): String = "${TODAY_MUSCLE_ROW}_${row.name.lowercase()}"

    val all: List<String> = listOf(
        TAB_TODAY,
        TAB_WORKOUTS,
        TAB_COMPANION,
        TAB_PROFILE,
        TODAY_SERVER_STATUS,
        TODAY_SERVER_VERSION,
        TODAY_REFRESH,
        WELCOME_PAGER,
        WELCOME_SKIP,
        WELCOME_NEXT,
        WELCOME_GET_STARTED,
        WELCOME_HAVE_ACCOUNT,
        SAVE_PROGRESS_SHEET,
        SAVE_PROGRESS_APPLE,
        SAVE_PROGRESS_GOOGLE,
        SAVE_PROGRESS_EMAIL,
        SAVE_PROGRESS_NOT_NOW,
        AUTH_APPLE,
        AUTH_GOOGLE,
        AUTH_EMAIL,
        AUTH_PASSWORD,
        AUTH_CREATE_ACCOUNT,
        AUTH_SIGN_IN,
        AUTH_MESSAGE,
        AUTH_SWITCH_CONFIRM,
        AUTH_SWITCH_CANCEL,
        CONSENT_SCREEN,
        CONSENT_AGE_CHECK,
        CONSENT_TERMS_CHECK,
        CONSENT_MARKETING_CHECK,
        CONSENT_CONTINUE,
        SIGN_IN_AGAIN_SCREEN,
        SIGN_IN_AGAIN_SIGN_IN,
        SIGN_IN_AGAIN_START_OVER,
        EMULATOR_ACCOUNT_EMAIL,
        EMULATOR_ACCOUNT_CONTINUE,
        ACCOUNT_SIGNED_IN_AS,
        ACCOUNT_PROVIDER,
        ACCOUNT_UID,
        ACCOUNT_SAVE_PROGRESS,
        ACCOUNT_SIGN_OUT,
        SIGN_OUT_CONFIRM,
        EXERCISES_SCREEN,
        EXERCISES_SEARCH,
        EXERCISES_FILTERS,
        EXERCISES_CHIPS,
        EXERCISES_FILTER_SHEET,
        EXERCISES_CLEAR_FILTERS,
        EXERCISES_COUNT,
        EXERCISES_GRID,
        EXERCISE_CARD,
        EXERCISES_EMPTY,
        EXERCISES_NO_RESULTS,
        EXERCISES_OFFLINE,
        EXERCISE_DETAIL,
        EXERCISE_DETAIL_NAME,
        EXERCISE_DETAIL_IMAGES,
        EXERCISE_DETAIL_STEPS,
        // M05
        TODAY_START_WORKOUT,
        WORKOUTS_PROGRAMS,
        WORKOUTS_EXERCISES,
        WORKOUTS_ADD,
        PROGRAMS_LIST,
        PROGRAMS_EMPTY,
        PROGRAM_CARD,
        PROGRAM_DETAIL,
        PROGRAM_VARIANT,
        PROGRAM_START,
        ALREADY_ACTIVE_RESUME,
        ALREADY_ACTIVE_DISCARD,
        SESSION_SCREEN,
        SESSION_COLLAPSE,
        SESSION_CLOCK,
        SESSION_FINISH,
        SESSION_COURSE,
        SESSION_EXERCISE_NAME,
        SESSION_HINT,
        SESSION_WEIGHT_MINUS,
        SESSION_WEIGHT_VALUE,
        SESSION_WEIGHT_PLUS,
        SESSION_REPS_MINUS,
        SESSION_REPS_VALUE,
        SESSION_REPS_PLUS,
        SESSION_DURATION_VALUE,
        SESSION_SET_ROW,
        SESSION_SET_CHECK,
        SESSION_COMPLETE_SET,
        SESSION_ADD_SET,
        SESSION_ADD_EXERCISE,
        SESSION_SWAP,
        ADD_SWAP_SHEET,
        REST_PANEL,
        REST_REMAINING,
        REST_MINUS,
        REST_PLUS,
        REST_SKIP,
        REST_NEXT,
        MINI_BAR,
        PR_CELEBRATION,
        FINISH_SHEET,
        FINISH_CONFIRM,
        FINISH_KEEP_GOING,
        FINISH_DISCARD,
        DISCARD_CONFIRM,
        SUMMARY_SCREEN,
        SUMMARY_PR,
        SUMMARY_VOLUME,
        SUMMARY_CALORIES,
        SUMMARY_DONE,
        NOTIF_PROMPT,
        NOTIF_PROMPT_ALLOW,
        NOTIF_PROMPT_NOT_NOW,
        EXERCISE_DETAIL_HISTORY,
        EXERCISE_DETAIL_ADD,
        // M04
        ONBOARDING_SCREEN,
        ONBOARDING_BACK,
        ONBOARDING_SKIP,
        ONBOARDING_CONTINUE,
        ONBOARDING_OPTION,
        ONBOARDING_DAYS_STEPPER,
        ONBOARDING_DAY_TOGGLE,
        ONBOARDING_LENGTH_CHIP,
        ONBOARDING_BODY_MAP,
        ONBOARDING_BODY_MAP_FLIP,
        ONBOARDING_BODY_MAP_VIEW,
        ONBOARDING_INJURY_CHIP,
        ONBOARDING_INJURY_NOTE,
        ONBOARDING_HEIGHT,
        ONBOARDING_WEIGHT,
        ONBOARDING_AGE,
        ONBOARDING_SEX,
        HEALTH_CONSENT_SCREEN,
        HEALTH_CONSENT_AGE_CHECK,
        HEALTH_CONSENT_AGREE,
        HEALTH_CONSENT_NOT_NOW,
        PROFILE_SCREEN,
        PROFILE_ACCOUNT_ROW,
        PROFILE_TRAINING_ROW,
        PROFILE_PRIVACY_ROW,
        ACCOUNT_UNITS,
        ACCOUNT_APPEARANCE,
        ACCOUNT_BODY_STATS,
        TRAINING_SAVE,
        PRIVACY_HEALTH_SWITCH,
        PRIVACY_WITHDRAW_CONFIRM,
        // M06
        SIGN_OUT_UNSYNCED_DIALOG,
        SIGN_OUT_RETRY_BACKUP,
        SIGN_OUT_DELETE,
        SIGN_OUT_CANCEL,
        SIGN_OUT_PROGRESS,
        SIGN_OUT_WORKOUT_DIALOG,
        SIGN_OUT_FINISH_WORKOUT,
        OWNERSHIP_SHEET,
        OWNERSHIP_ADD_TO_ACCOUNT,
        OWNERSHIP_DELETE_LOCAL,
        OWNERSHIP_SIGN_IN_PREVIOUS,
        ACCOUNT_LAST_BACKUP,
        // M07
        TODAY_SCREEN,
        TODAY_WEEK_SESSIONS,
        TODAY_WEEK_VOLUME,
        TODAY_WEEK_CALORIES,
        TODAY_WEEK_STREAK,
        TODAY_CARD_START,
        TODAY_HISTORY_ROW,
        TODAY_SEE_ALL,
        HISTORY_LIST,
        HISTORY_ROW,
        HISTORY_DETAIL_REPEAT,
        HISTORY_DETAIL_MENU,
        HISTORY_DETAIL_DELETE,
        HISTORY_DELETE_CONFIRM,
        MUSCLE_MAP_PERIOD,
        MUSCLE_MAP_OPEN,
        // M10
        COMPANION_SCREEN,
        COMPANION_CONSENT_GATE,
        COMPANION_CONSENT_REVIEW,
        COMPANION_SETUP_SCREEN,
        COMPANION_NAME,
        COMPANION_PREVIEW,
        COMPANION_SAVE,
        CHAT_SCREEN,
        CHAT_INPUT,
        CHAT_SEND,
        CHAT_MESSAGE_USER,
        CHAT_MESSAGE_ASSISTANT,
        CHAT_TYPING,
        CHAT_BANNER,
        CHAT_RETRY,
        CHAT_MENU,
        CHAT_EDIT_COMPANION,
        PLAN_CARD,
        PLAN_CARD_TITLE,
        PLAN_CARD_EXERCISE,
        PLAN_CARD_START,
        PLAN_CARD_DISMISS,
        REPORT_SHEET,
        REPORT_COMMENT,
        REPORT_SEND,
        SUMMARY_AI_LINE,
        // M11
        PROFILE_MEMORY_ROW,
        PROFILE_COACH_ROW,
        MEMORY_SCREEN,
        MEMORY_INTRO,
        MEMORY_ITEM,
        MEMORY_ITEM_EDIT,
        MEMORY_ITEM_DELETE,
        MEMORY_EMPTY,
        MEMORY_CONSENT_GATE,
        MEMORY_CONSENT_REVIEW,
        MEMORY_OFFLINE,
        MEMORY_RETRY,
        MEMORY_CLEAR_ALL,
        MEMORY_CLEAR_CONFIRM,
        MEMORY_CLEAR_CANCEL,
        MEMORY_EDIT_SHEET,
        MEMORY_EDIT_TEXT,
        MEMORY_EDIT_SAVE,
        MEMORY_EDIT_DELETE,
        CHAT_MEMORY_CHIP,
        CHAT_MEMORY_UNDO,
        // M17
        PRIVACY_ANALYTICS_SWITCH,
        PRIVACY_AD_SWITCH,
        PRIVACY_MARKETING_SWITCH,
        PRIVACY_EXPORT_ROW,
        PRIVACY_EXPORT_STATUS,
        PRIVACY_DELETE_ROW,
        PRIVACY_DELETE_CONFIRM,
        PRIVACY_DELETE_CANCEL,
        WELCOME_NOTICE,
        COMPANION_RESET_ROW,
        COMPANION_RESET_KEEP_MEMORY,
        COMPANION_RESET_DELETE_MEMORY,
    ) + BalanceRow.entries.map(::todayMuscleRow) +
        CompanionRules.ALLOWED_FACES.indices.map(::companionFace) +
        SEEDED_PERSONA_KEYS.map(::companionPersona) +
        (0 until SUGGESTION_COUNT).map(::chatSuggestion) +
        ReportReason.ALL.map(::reportReason) +
        MemoryCategory.GROUP_ORDER.map(::memoryGroup) +
        MemoryCategory.ALL.map(::memoryEditCategory)
}
