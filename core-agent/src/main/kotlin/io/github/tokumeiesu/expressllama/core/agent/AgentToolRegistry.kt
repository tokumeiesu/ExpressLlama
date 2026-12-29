package io.github.tokumeiesu.expressllama.core.agent

/**
 * Built-in catalog of 40 real, working AI agent tools covering web access, filesystem,
 * Linux/Android commands, system info, task planning, goals, memory, subagents,
 * scheduling, user interaction, skills/MCP, and diffusion.cpp image generation.
 */
object AgentToolRegistry {
    val ALL_TOOLS: List<AgentToolDefinition> = listOf(
        // --- Internet / Web (4) ---
        tool(
            "web_search", "Web検索", ToolCategory.WEB, ToolRisk.READ_ONLY,
            "インターネット上で最新情報を検索し、タイトル・URL・要約を返します。",
            """{"type":"object","properties":{"query":{"type":"string","description":"検索クエリ"},"max_results":{"type":"integer","description":"最大件数(1-10)","default":5}},"required":["query"]}""",
        ),
        tool(
            "read_webpage", "Webページを読む", ToolCategory.WEB, ToolRisk.READ_ONLY,
            "指定URLのWebページを取得し、HTMLを整形して本文テキストを返します。",
            """{"type":"object","properties":{"url":{"type":"string","description":"http/https URL"},"max_chars":{"type":"integer","description":"最大文字数","default":16000}},"required":["url"]}""",
        ),
        tool(
            "http_request", "HTTPリクエスト", ToolCategory.WEB, ToolRisk.SAFE_WRITE,
            "REST API等へGET/POST/HEADリクエストを送信し、ステータスと本文を返します。",
            """{"type":"object","properties":{"url":{"type":"string"},"method":{"type":"string","default":"GET"},"headers":{"type":"object"},"body":{"type":"string"},"max_chars":{"type":"integer","default":12000}},"required":["url"]}""",
        ),
        tool(
            "download_file", "ファイルダウンロード", ToolCategory.WEB, ToolRisk.SAFE_WRITE,
            "URLからファイルをダウンロードしてローカルパスへ保存します。",
            """{"type":"object","properties":{"url":{"type":"string"},"path":{"type":"string","description":"保存先パス"}},"required":["url","path"]}""",
        ),

        // --- Computer Files (10) ---
        tool(
            "list_dir", "ディレクトリ一覧", ToolCategory.FILES, ToolRisk.READ_ONLY,
            "指定フォルダ内のファイル・サブフォルダ一覧とサイズを返します。",
            """{"type":"object","properties":{"path":{"type":"string","description":"対象パス（省略時はワークスペース）"}}}""",
        ),
        tool(
            "read_file", "ファイル読み込み", ToolCategory.FILES, ToolRisk.READ_ONLY,
            "テキストファイルを指定行範囲で読み込みます。",
            """{"type":"object","properties":{"path":{"type":"string"},"start_line":{"type":"integer","default":1},"end_line":{"type":"integer","default":300}},"required":["path"]}""",
        ),
        tool(
            "write_file", "ファイル書き込み", ToolCategory.FILES, ToolRisk.SAFE_WRITE,
            "ファイルを作成・上書き、または末尾へ追記します。",
            """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"},"append":{"type":"boolean","default":false}},"required":["path","content"]}""",
        ),
        tool(
            "edit_file", "ファイル部分編集", ToolCategory.FILES, ToolRisk.SAFE_WRITE,
            "ファイル内の完全一致する文字列を置換して編集します。",
            """{"type":"object","properties":{"path":{"type":"string"},"target":{"type":"string"},"replacement":{"type":"string"}},"required":["path","target","replacement"]}""",
        ),
        tool(
            "delete_file", "ファイル削除", ToolCategory.FILES, ToolRisk.HIGH,
            "ファイルまたは空でないディレクトリを削除します。",
            """{"type":"object","properties":{"path":{"type":"string"},"recursive":{"type":"boolean","default":false}},"required":["path"]}""",
        ),
        tool(
            "search_files", "ファイル名検索", ToolCategory.FILES, ToolRisk.READ_ONLY,
            "フォルダ配下からパターンに一致するファイルパスを検索します。",
            """{"type":"object","properties":{"path":{"type":"string"},"pattern":{"type":"string"},"max_results":{"type":"integer","default":50}},"required":["pattern"]}""",
        ),
        tool(
            "grep_text", "テキスト検索(grep)", ToolCategory.FILES, ToolRisk.READ_ONLY,
            "ファイル群から正規表現・キーワードに一致する行を検索します。",
            """{"type":"object","properties":{"path":{"type":"string"},"query":{"type":"string"},"ignore_case":{"type":"boolean","default":true},"max_results":{"type":"integer","default":50}},"required":["query"]}""",
        ),
        tool(
            "file_info", "ファイル情報取得", ToolCategory.FILES, ToolRisk.READ_ONLY,
            "ファイルのサイズ・更新日時・権限・種別・SHA-256を返します。",
            """{"type":"object","properties":{"path":{"type":"string"},"hash":{"type":"boolean","default":false}},"required":["path"]}""",
        ),
        tool(
            "move_file", "ファイル移動・名前変更", ToolCategory.FILES, ToolRisk.SAFE_WRITE,
            "ファイルやフォルダを移動またはリネームします。",
            """{"type":"object","properties":{"source":{"type":"string"},"destination":{"type":"string"}},"required":["source","destination"]}""",
        ),
        tool(
            "copy_file", "ファイルコピー", ToolCategory.FILES, ToolRisk.SAFE_WRITE,
            "ファイルやフォルダをコピーします。",
            """{"type":"object","properties":{"source":{"type":"string"},"destination":{"type":"string"}},"required":["source","destination"]}""",
        ),

        // --- Commands & Linux (6) ---
        tool(
            "run_command", "コマンド実行", ToolCategory.COMMAND, ToolRisk.HIGH,
            "シェルコマンドを実行します。DroidDeck Linuxプラグイン導入時はUbuntu proot内で、未導入時はAndroidシェルで実行します。",
            """{"type":"object","properties":{"command":{"type":"string"},"cwd":{"type":"string"},"timeout_seconds":{"type":"integer","default":60}},"required":["command"]}""",
        ),
        tool(
            "run_linux_command", "Linuxコマンド実行", ToolCategory.COMMAND, ToolRisk.HIGH,
            "DroidDeck Ubuntu proot環境内でLinuxコマンドを明示的に実行します。",
            """{"type":"object","properties":{"command":{"type":"string"},"cwd":{"type":"string","default":"/root"},"timeout_seconds":{"type":"integer","default":90}},"required":["command"]}""",
        ),
        tool(
            "background_command", "バックグラウンド実行", ToolCategory.COMMAND, ToolRisk.HIGH,
            "長時間コマンドをバックグラウンドジョブとして開始し、job_idを返します。",
            """{"type":"object","properties":{"command":{"type":"string"},"cwd":{"type":"string"}},"required":["command"]}""",
        ),
        tool(
            "check_process", "プロセス状況確認", ToolCategory.COMMAND, ToolRisk.READ_ONLY,
            "バックグラウンドジョブの状態と最新出力ログを取得します。",
            """{"type":"object","properties":{"job_id":{"type":"string"}}}""",
        ),
        tool(
            "kill_process", "プロセス停止", ToolCategory.COMMAND, ToolRisk.HIGH,
            "実行中のバックグラウンドジョブを強制停止します。",
            """{"type":"object","properties":{"job_id":{"type":"string"}},"required":["job_id"]}""",
        ),
        tool(
            "install_package", "Linuxパッケージ導入", ToolCategory.COMMAND, ToolRisk.HIGH,
            "Linux環境でaptまたはpipを使ってパッケージをインストールします。",
            """{"type":"object","properties":{"manager":{"type":"string","enum":["apt","pip"],"default":"apt"},"package":{"type":"string"}},"required":["package"]}""",
        ),

        // --- System Info & Date/Time (4) ---
        tool(
            "get_system_info", "端末・PC情報取得", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "SoC・GPU・RAM・ストレージ空き容量・OS・バッテリー・温度・IP・導入済みプラグイン状態を返します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "get_datetime", "日付と時刻", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "現在の日付・時刻・曜日・タイムゾーン・Unixエポック秒を返します。",
            """{"type":"object","properties":{"timezone":{"type":"string","description":"例: Asia/Tokyo（省略時は端末設定）"}}}""",
        ),
        tool(
            "list_installed_engines", "エンジン一覧", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "導入済み推論エンジン（Snapdragon/Vulkan/Linux/SD）と対応機能・最適化フラグを返します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "get_model_info", "モデル情報取得", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "現在ロード中のモデル・量子化・コンテキスト上限・実測速度(tok/s)・使用率を返します。",
            """{"type":"object","properties":{}}""",
        ),

        // --- Task Planning & Goals (5) ---
        tool(
            "update_plan", "タスク計画更新", ToolCategory.PLANNING, ToolRisk.READ_ONLY,
            "ユーザーへ表示する段階的タスク計画リストを更新します。",
            """{"type":"object","properties":{"steps":{"type":"array","items":{"type":"object","properties":{"title":{"type":"string"},"status":{"type":"string","enum":["pending","in_progress","done","failed","skipped"]}},"required":["title","status"]}}},"required":["steps"]}""",
        ),
        tool(
            "get_plan", "タスク計画取得", ToolCategory.PLANNING, ToolRisk.READ_ONLY,
            "現在のタスク計画と進捗状態を取得します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "create_goal", "タスク目標作成", ToolCategory.PLANNING, ToolRisk.SAFE_WRITE,
            "達成条件付きの永続的なタスク目標を作成します。",
            """{"type":"object","properties":{"title":{"type":"string"},"criteria":{"type":"string"}},"required":["title","criteria"]}""",
        ),
        tool(
            "update_goal", "タスク目標更新", ToolCategory.PLANNING, ToolRisk.SAFE_WRITE,
            "既存目標の進捗メモや状態(active/completed/paused/failed)を更新します。",
            """{"type":"object","properties":{"id":{"type":"string"},"status":{"type":"string"},"progress_note":{"type":"string"}},"required":["id"]}""",
        ),
        tool(
            "list_goals", "タスク目標一覧", ToolCategory.PLANNING, ToolRisk.READ_ONLY,
            "保存済みのタスク目標一覧を返します。",
            """{"type":"object","properties":{}}""",
        ),

        // --- Persistent Memory (3) ---
        tool(
            "memory_save", "メモリ保存", ToolCategory.MEMORY, ToolRisk.SAFE_WRITE,
            "将来の会話でも参照できるよう重要な事実・好みを永続メモリに保存します。",
            """{"type":"object","properties":{"key":{"type":"string"},"value":{"type":"string"},"tags":{"type":"array","items":{"type":"string"}}},"required":["key","value"]}""",
        ),
        tool(
            "memory_read", "メモリ読み込み", ToolCategory.MEMORY, ToolRisk.READ_ONLY,
            "キーを指定してメモリ値を読み込みます。",
            """{"type":"object","properties":{"key":{"type":"string"}},"required":["key"]}""",
        ),
        tool(
            "memory_search", "メモリ検索", ToolCategory.MEMORY, ToolRisk.READ_ONLY,
            "キーワードまたはタグで永続メモリを検索します。",
            """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
        ),

        // --- Subagents (2) ---
        tool(
            "invoke_subagent", "サブエージェント起動", ToolCategory.SUBAGENT, ToolRisk.SAFE_WRITE,
            "独立したコンテキストでサブエージェントを起動し、調査・要約・コード分析の結果を返します。",
            """{"type":"object","properties":{"role":{"type":"string","description":"役割名"},"task":{"type":"string","description":"依頼内容"},"allow_web":{"type":"boolean","default":false}},"required":["role","task"]}""",
        ),
        tool(
            "list_subagents", "サブエージェント履歴", ToolCategory.SUBAGENT, ToolRisk.READ_ONLY,
            "起動済み・完了済みのサブエージェント実行履歴を返します。",
            """{"type":"object","properties":{}}""",
        ),

        // --- Task Schedule (3) ---
        tool(
            "schedule_task", "タスクスケジュール", ToolCategory.SCHEDULE, ToolRisk.SAFE_WRITE,
            "指定秒数後または定期的な間隔で実行するタスクをスケジュールします。",
            """{"type":"object","properties":{"title":{"type":"string"},"prompt":{"type":"string"},"delay_seconds":{"type":"integer"},"interval_minutes":{"type":"integer"}},"required":["title","prompt"]}""",
        ),
        tool(
            "list_scheduled_tasks", "スケジュール一覧", ToolCategory.SCHEDULE, ToolRisk.READ_ONLY,
            "登録済みのスケジュールタスク一覧を返します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "cancel_scheduled_task", "スケジュール削除", ToolCategory.SCHEDULE, ToolRisk.SAFE_WRITE,
            "スケジュールタスクをキャンセル・削除します。",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""",
        ),

        // --- User Interaction (1) ---
        tool(
            "ask_user", "ユーザーに質問", ToolCategory.INTERACTION, ToolRisk.READ_ONLY,
            "仕様の選択や確認が必要なときに、選択肢ボタン付きでユーザーへ質問します。",
            """{"type":"object","properties":{"question":{"type":"string"},"options":{"type":"array","items":{"type":"string"}},"allow_free_text":{"type":"boolean","default":true}},"required":["question"]}""",
        ),

        // --- Skills & MCP (4) ---
        tool(
            "list_skills", "スキル一覧", ToolCategory.SKILLS, ToolRisk.READ_ONLY,
            "導入済みSKILL.mdスキルの一覧と説明を返します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "read_skill", "スキル読み込み", ToolCategory.SKILLS, ToolRisk.READ_ONLY,
            "指定したスキルの手順書(SKILL.md本文)を読み込みます。",
            """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""",
        ),
        tool(
            "save_skill", "スキル作成・更新", ToolCategory.SKILLS, ToolRisk.SAFE_WRITE,
            "再利用可能なSKILL.mdスキルを保存します。",
            """{"type":"object","properties":{"name":{"type":"string"},"description":{"type":"string"},"body":{"type":"string"}},"required":["name","description","body"]}""",
        ),
        tool(
            "call_mcp_tool", "MCPツール実行", ToolCategory.SKILLS, ToolRisk.HIGH,
            "登録済みHTTP MCPサーバーのツールを呼び出します。",
            """{"type":"object","properties":{"server":{"type":"string"},"tool":{"type":"string"},"arguments":{"type":"object"}},"required":["server","tool"]}""",
        ),

        // --- Media / diffusion.cpp (1) ---
        tool(
            "generate_image", "画像生成(diffusion.cpp)", ToolCategory.MEDIA, ToolRisk.SAFE_WRITE,
            "LLMを一時スリープ/停止してRAMを解放し、stable-diffusion.cppで画像を生成・会話へ埋め込んだ後にLLMを再ロードして会話を再開します。",
            """{"type":"object","properties":{"prompt":{"type":"string","description":"英語推奨の詳細な画像生成プロンプト"},"negative_prompt":{"type":"string","default":""},"width":{"type":"integer","default":512},"height":{"type":"integer","default":512},"steps":{"type":"integer","default":0,"description":"0でモデル最適値を自動選択"},"cfg_scale":{"type":"number","default":0,"description":"0でモデル最適値を自動選択"},"seed":{"type":"integer","default":-1}},"required":["prompt"]}""",
        ),

        // --- ARTEMIS / Shizuku / Standalone Wireless ADB Android Control (10) ---
        tool(
            "android_device_state", "Android状態・権限確認", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "現在の画面フォーカス・解像度・バッテリーと、Android操作権限（Root / Shizuku / Wireless Debugging ADB）を確認します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "android_ui_dump", "画面UIツリー取得", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "uiautomator dump で現在表示中のUI階層XML（テキスト・座標）を取得します。",
            """{"type":"object","properties":{}}""",
        ),
        tool(
            "android_tap", "画面タップ", ToolCategory.COMMAND, ToolRisk.HIGH,
            "指定した画面座標 (x, y) をタップします。",
            """{"type":"object","properties":{"x":{"type":"integer"},"y":{"type":"integer"}},"required":["x","y"]}""",
        ),
        tool(
            "android_swipe", "画面スワイプ", ToolCategory.COMMAND, ToolRisk.HIGH,
            "座標 (x1, y1) から (x2, y2) へスワイプします。",
            """{"type":"object","properties":{"x1":{"type":"integer"},"y1":{"type":"integer"},"x2":{"type":"integer"},"y2":{"type":"integer"},"duration_ms":{"type":"integer","default":300}},"required":["x1","y1","x2","y2"]}""",
        ),
        tool(
            "android_type", "テキスト入力", ToolCategory.COMMAND, ToolRisk.HIGH,
            "現在フォーカス中の入力欄へテキストを入力します。",
            """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
        ),
        tool(
            "android_keyevent", "キー送信", ToolCategory.COMMAND, ToolRisk.HIGH,
            "KEYCODE_HOME / KEYCODE_BACK / KEYCODE_ENTER などのキーイベントを送信します。",
            """{"type":"object","properties":{"code":{"type":"string"}},"required":["code"]}""",
        ),
        tool(
            "android_screenshot", "スクリーンショット", ToolCategory.SYSTEM, ToolRisk.SAFE_WRITE,
            "現在のAndroid画面をPNGとして保存します。",
            """{"type":"object","properties":{"path":{"type":"string","default":"/storage/emulated/0/Download/ExpressLlama/screen.png"}}}""",
        ),
        tool(
            "android_launch_app", "アプリ起動", ToolCategory.COMMAND, ToolRisk.SAFE_WRITE,
            "パッケージ名を指定してAndroidアプリを起動します。",
            """{"type":"object","properties":{"package":{"type":"string"}},"required":["package"]}""",
        ),
        tool(
            "android_list_apps", "アプリ一覧", ToolCategory.SYSTEM, ToolRisk.READ_ONLY,
            "端末にインストールされたアプリパッケージ一覧を取得します。",
            """{"type":"object","properties":{"filter":{"type":"string","default":""}}}""",
        ),
        tool(
            "android_adb_shell", "Android ADBシェル", ToolCategory.COMMAND, ToolRisk.HIGH,
            "Root / Shizuku / ワイヤレスデバッグ ADB 経由で任意の Android シェルコマンドを実行します。",
            """{"type":"object","properties":{"command":{"type":"string"},"timeout_seconds":{"type":"integer","default":25}},"required":["command"]}""",
        ),
    )

    // Note: 4 + 10 + 6 + 4 + 5 + 3 + 2 + 3 + 1 + 4 + 1 + 10 = 53 real tools (badge shows live enabled count!).
    fun byId(id: String): AgentToolDefinition? = ALL_TOOLS.firstOrNull { it.id == id }

    fun enabledTools(
        disabledIds: Set<String>,
        webEnabled: Boolean,
        permissionMode: AgentPermissionMode,
        includeMedia: Boolean = true,
    ): List<AgentToolDefinition> = ALL_TOOLS.filter { t ->
        if (t.id in disabledIds) return@filter false
        if (!webEnabled && t.category == ToolCategory.WEB) return@filter false
        if (!includeMedia && t.category == ToolCategory.MEDIA) return@filter false
        if (permissionMode == AgentPermissionMode.PLAN && permissionMode.isBlockedInPlanMode(t)) return@filter false
        true
    }

    /**
     * Intent-based tool selector so casual chat ("こんにちは") sends 0 tool schemas (~0 extra tokens)
     * instead of dumping ~4,000 tokens of JSON schemas into every prompt (critical for MoE GEMV prefill speed).
     */
    fun selectToolsForMessage(
        userText: String,
        enabledTools: List<AgentToolDefinition>,
        smartAutoSelect: Boolean = true,
        conversationUsedTools: Boolean = false,
    ): List<AgentToolDefinition> {
        if (!smartAutoSelect || enabledTools.isEmpty()) return enabledTools
        val q = userText.lowercase()
        val categories = linkedSetOf<ToolCategory>()

        val hasUrl = q.contains("http://") || q.contains("https://") || q.contains("www.")
        if (hasUrl || matchesAny(
                q,
                "検索", "調べて", "調べ", "最新", "ニュース", "天気", "株価", "価格", "今日", "現在",
                "web", "search", "google", "url", "ページ", "サイト", "ダウンロード", "download", "api", "http",
            )
        ) {
            categories += ToolCategory.WEB
        }
        if (matchesAny(
                q,
                "ファイル", "フォルダ", "ディレクトリ", "保存", "読み込み", "読み込", "書き込", "編集", "削除",
                "コピー", "移動", "リネーム", "検索して", "grep", ".txt", ".md", ".kt", ".py", ".js", ".json",
                "file", "folder", "dir", "read ", "write ", "edit ", "delete ",
            )
        ) {
            categories += ToolCategory.FILES
        }
        if (matchesAny(
                q,
                "コマンド", "シェル", "ターミナル", "linux", "ubuntu", "apt", "pip", "インストール", "パッケージ",
                "プロセス", "実行", "bash", "shell", "command", "terminal", "install", "docker", "git ",
                "python", "node ", "curl ", "wget ", "ls ", "cat ", "mkdir", "chmod",
            )
        ) {
            categories += ToolCategory.COMMAND
            categories += ToolCategory.FILES
        }
        if (matchesAny(
                q,
                "端末", "スペック", "cpu", "gpu", "ram", "メモリ残量", "空き容量", "ストレージ", "バッテリー", "電池",
                "温度", "ipアドレス", "モデル情報", "エンジン", "トークン", "何時", "何日", "日付", "時刻", "曜日",
                "今日の日付", "今何時", "date", "time", "system info", "hardware",
                "adb", "shizuku", "タップ", "スワイプ", "アプリ起動", "スクショ", "スクリーンショット", "画面操作", "android",
            )
        ) {
            categories += ToolCategory.SYSTEM
            if (matchesAny(q, "adb", "shizuku", "タップ", "スワイプ", "アプリ起動", "画面操作", "キー")) {
                categories += ToolCategory.COMMAND
            }
        }
        if (matchesAny(q, "計画", "タスク", "手順", "目標", "ゴール", "plan", "goal", "todo")) {
            categories += ToolCategory.PLANNING
        }
        if (matchesAny(q, "記憶", "覚えて", "覚えといて", "メモ", "思い出", "remember", "memory")) {
            categories += ToolCategory.MEMORY
        }
        if (matchesAny(q, "サブエージェント", "分担", "並列", "subagent", "delegate")) {
            categories += ToolCategory.SUBAGENT
        }
        if (matchesAny(q, "スケジュール", "リマインド", "予約", "定期", "タイマー", "分後", "時間後", "schedule", "remind", "cron")) {
            categories += ToolCategory.SCHEDULE
        }
        if (matchesAny(q, "質問して", "確認して", "選択肢", "ask me", "ask_user")) {
            categories += ToolCategory.INTERACTION
        }
        if (matchesAny(q, "スキル", "skill", "mcp")) {
            categories += ToolCategory.SKILLS
        }
        if (matchesAny(
                q,
                "画像", "イラスト", "絵を", "写真", "生成して", "描いて", "描画", "ビジュアル",
                "image", "draw", "paint", "picture", "photo", "illustration", "diffusion", "stable diffusion",
            )
        ) {
            categories += ToolCategory.MEDIA
        }

        if (categories.isEmpty()) {
            return if (conversationUsedTools) {
                enabledTools.filter { it.category in setOf(ToolCategory.FILES, ToolCategory.COMMAND, ToolCategory.WEB, ToolCategory.SYSTEM) }.take(8)
            } else {
                emptyList()
            }
        }
        return enabledTools.filter { it.category in categories }
    }

    private fun matchesAny(text: String, vararg keywords: String): Boolean =
        keywords.any { text.contains(it) }

    private fun tool(
        id: String,
        displayName: String,
        category: ToolCategory,
        risk: ToolRisk,
        description: String,
        schema: String,
    ) = AgentToolDefinition(
        id = id,
        displayName = displayName,
        description = description,
        category = category,
        risk = risk,
        parametersSchemaJson = schema,
    )
}
