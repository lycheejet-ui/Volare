# Validation Report — Case-Sensitive English Lexicon

- 生成日期：2026-12-18
- 数据版本：1.0.0

## 1. 总体统计

| 指标 | 数值 |
|---|---|
| canonical 词条总数 | 328 |
| 已验证（verified） | 53 |
| 待核实（unverified） | 275 |
| 来源验证比例 | 16.2% |
| 已嵌入构建词库（embed_in_ime） | 312 |
| 歧义词条（ambiguous） | 18 |
| 输入别名总数 | 346 |

## 2. 分类分布

| 分类 | 词条数 | 已验证 | 待核实 |
|---|---|---|---|
| communication | 21 | 1 | 20 |
| software_os | 26 | 14 | 12 |
| ai_llm | 28 | 8 | 20 |
| programming | 73 | 13 | 60 |
| company_brand | 52 | 4 | 48 |
| hardware_electronics | 35 | 4 | 31 |
| network_standard | 16 | 0 | 16 |
| product_service | 58 | 9 | 49 |
| science_math_medicine | 16 | 0 | 16 |
| special_casing | 3 | 0 | 3 |

## 3. 质量检查结果

- [x] canonical 非空
- [x] ID 唯一
- [x] canonical 大小写不敏感唯一
- [x] 别名映射无冲突（每个别名仅指向一个 canonical）
- [x] 嵌入词条 input_code 小写唯一，无重复词条
- [x] 所有 verified 词条具备有效 `source_url` 与 `source_name`
- [x] `input_code` 仅含字母数字，可被构建脚本接受
- [x] JSON/CSV 可解析，字段完整
- [x] `volare_eng_brands.tsv` 与 JSON 中 `embed_in_ime=true` 词条完全一致
- [x] 歧义词条 18 条已标记且默认不嵌入构建词库

## 4. 歧义词条（仅候选，不自动覆盖普通词）

`Apple`, `Windows`, `Java`, `Python`, `Rust`, `Swift`, `Pixel`, `Chrome`, `Cursor`, `Finder`, `Zoom`, `Unity`, `Notion`, `Ruby`, `ARM`, `Outlook`, `Thread`, `Matter`

## 5. 待核实条目（unverified）

共 275 条。以下为完整列表（按分类）：

- **communication**（20）：GPS, VoLTE, VoNR, VoWiFi, LTE, eSIM, DSDS, DSDA, HPUE, mmWave, FR1, FR2, RFFE, GNSS, UL-MIMO, DL-MIMO, 5G, 6G, NR, RF
- **software_os**（12）：Windows, Linux, Ubuntu, Debian, GitLab, Chromium, HarmonyOS, MIUI, ColorOS, Bitbucket, OpenWrt, Finder
- **ai_llm**（20）：Gemini, AI, Copilot, CodeBuddy, Codex, Perplexity, Mistral, Grok, Midjourney, Ollama, LangChain, Llama, Kimi, Doubao, Sora, Windsurf, Siri, DeepMind, GLM, Cursor
- **programming**（60）：IntelliJ, Java, TypeScript, JavaScript, Golang, Rust, Swift, Markdown, JSON, YAML, SQLite, PostgreSQL, MySQL, Redis, GraphQL, API, SDK, CLI, GUI, TestFlight, PowerShell, TensorFlow, Firebase, Colab, PyTorch, NumPy, FastAPI, Django, Angular, Svelte, TailwindCSS, WebAssembly, WebGL, gRPC, Protobuf, Kafka, RabbitMQ, Elasticsearch, MongoDB, MariaDB, Nginx, Jenkins, Terraform, Ansible, Prometheus, Grafana, Maven, CMake, Webpack, Vite, ESLint, Prettier, Flutter, PHP, Scala, Dart, Blender, CUDA, Unity, Ruby
- **company_brand**（48）：Motorola, Apple, Garmin, JetBrains, NVIDIA, AMD, Intel, Qualcomm, Samsung, Xiaomi, Huawei, OnePlus, Sony, Nintendo, Tesla, SpaceX, Waymo, Fitbit, Tencent, Alibaba, Baidu, NetEase, Meituan, OPPO, vivo, Redmi, iQOO, Cloudflare, Vercel, Netlify, BYD, MediaTek, TSMC, ASML, Broadcom, Texas Instruments, Adobe, Oracle, SAP, IBM, Cisco, Dell, Lenovo, ASUS, Acer, DJI, Dynaudio, 3Com
- **hardware_electronics**（31）：Snapdragon, CPU, GPU, NPU, SSD, OLED, AMOLED, LCD, HDR, HDMI, Thunderbolt, DisplayPort, RTX, GTX, Ryzen, Dimensity, DDR5, UFS, USB-C, MIPI, I2C, SPI, FPGA, SoC, PMIC, ADC, DAC, PLL, LDO, PDN, ARM
- **network_standard**（16）：HTTP, HTTPS, SSH, Bluetooth, NFC, WebRTC, WebSocket, TCP/IP, DNS, DHCP, IPv4, IPv6, Bluetooth LE, Zigbee, Thread, Matter
- **product_service**（49）：Volare, iPhone, iPad, MacBook, AirPods, Pixel, YouTube, Reddit, Telegram, WhatsApp, WeChat, Bilibili, PDF, PPT, iMessage, FaceTime, AirDrop, AirPlay, HomePod, Apple TV, Apple Pay, SharePoint, Xbox, LinkedIn, Obsidian, Figma, Slack, Discord, Spotify, Netflix, TikTok, Instagram, Facebook, Twitter, Bluesky, PayPal, eBay, PlayStation, WeCom, Alipay, Taobao, Douyin, Weibo, Zhihu, Xiaohongshu, AWS, GCP, Zoom, Notion
- **science_math_medicine**（16）：LaTeX, MATLAB, IEEE, NASA, CERN, PCR, DNA, RNA, pH, dB, dBm, kHz, MHz, GHz, mAh, kWh
- **special_casing**（3）：DIY, China, VIP

## 6. 覆盖范围声明

本词库为广度优先的第一版，并非全球所有大小写敏感名称的全集；未收录的长尾术语与未核实拼写需在后续批次补充来源后加入。
