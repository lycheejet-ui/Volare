package com.kingzcheung.xime.data

/**
 * Volare 离线 Emoji 中英文 + 拼音关键词搜索引擎（无网络请求，毫秒级本地检索）。
 *
 * 开源数据归属：离线关键词表依据 Unicode CLDR Emoji Short Names（Unicode License v3）精简整理，
 * 并结合内置 [EmojiData] 全部分类构建中英文双语检索索引。
 */
object EmojiSearchIndex {

    data class EmojiKeywordEntry(
        val emoji: String,
        val keywords: String,
        val category: String,
    )

    internal val entries: List<EmojiKeywordEntry> = listOf(
        // 笑脸与表情
        EmojiKeywordEntry("😀", "笑脸 开心 大笑 露齿笑 kaixin xiao happy grin smile", "笑脸"),
        EmojiKeywordEntry("😃", "大笑 高兴 开心 haha happy smile", "笑脸"),
        EmojiKeywordEntry("😄", "眯眼笑 开心 愉快 xiao happy grin", "笑脸"),
        EmojiKeywordEntry("😁", "露齿 开心 嘿嘿 xiao beaming grin", "笑脸"),
        EmojiKeywordEntry("😆", "哈哈 大笑 爽朗 laugh xd", "笑脸"),
        EmojiKeywordEntry("😅", "尴尬 汗 苦笑 擦汗 sweat awkward nervous", "笑脸"),
        EmojiKeywordEntry("🤣", "笑哭 笑趴 打滚 哈哈哈 xiaoku rofl lmao", "笑脸"),
        EmojiKeywordEntry("😂", "笑哭 喜极而泣 哈哈 xiaoku joy laugh cry tears", "笑脸"),
        EmojiKeywordEntry("🙂", "微笑 礼貌 呵呵 weixiao slight smile", "笑脸"),
        EmojiKeywordEntry("🙃", "倒脸 无语 微笑倒置 upside down silly", "笑脸"),
        EmojiKeywordEntry("😉", "眨眼 调皮 暗送秋波 wink blink", "笑脸"),
        EmojiKeywordEntry("😊", "害羞 微笑 开心 blush warm smile", "笑脸"),
        EmojiKeywordEntry("😇", "天使 光环 善良 angel halo innocent", "笑脸"),
        EmojiKeywordEntry("🥰", "比心 爱 幸福 喜欢 ai love hearts smiling", "笑脸"),
        EmojiKeywordEntry("😍", "花痴 喜欢 爱慕 星星眼 ai love heart eyes", "笑脸"),
        EmojiKeywordEntry("🤩", "崇拜 星星眼 惊艳 star struck wow", "笑脸"),
        EmojiKeywordEntry("😘", "飞吻 亲亲 么么哒 kiss love mua", "笑脸"),
        EmojiKeywordEntry("😋", "美味 好吃 馋 吐舌 yum delicious tasty", "笑脸"),
        EmojiKeywordEntry("😛", "吐舌 调皮 tongue playful", "笑脸"),
        EmojiKeywordEntry("😜", "单眼吐舌 搞怪 俏皮 wink tongue", "笑脸"),
        EmojiKeywordEntry("🤪", "滑稽 疯癫 搞怪 zany crazy silly", "笑脸"),
        EmojiKeywordEntry("🤑", "发财 钱 财迷 money dollar rich", "笑脸"),
        EmojiKeywordEntry("🤗", "拥抱 抱抱 hug baobao", "笑脸"),
        EmojiKeywordEntry("🤭", "偷笑 捂嘴 giggle shy", "笑脸"),
        EmojiKeywordEntry("🤫", "安静 嘘 shh quiet silent", "笑脸"),
        EmojiKeywordEntry("🤔", "思考 想一想 疑问 sikao think hmm", "笑脸"),
        EmojiKeywordEntry("🫡", "敬礼 收到 致敬 salute yes sir", "笑脸"),
        EmojiKeywordEntry("🤐", "闭嘴 保密 沉默 zip quiet secret", "笑脸"),
        EmojiKeywordEntry("🤨", "挑眉 怀疑 质疑 doubt eyebrow suspicious", "笑脸"),
        EmojiKeywordEntry("😐", "面无表情 淡定 neutral meh", "笑脸"),
        EmojiKeywordEntry("😑", "无语 冷静 wuyu expressionless", "笑脸"),
        EmojiKeywordEntry("😶‍🌫️", "迷茫 烟雾 隐身 fog cloud mind", "笑脸"),
        EmojiKeywordEntry("😏", "坏笑 得意 smirk sly", "笑脸"),
        EmojiKeywordEntry("😒", "白眼 不爽 嫌弃 unamused side eye", "笑脸"),
        EmojiKeywordEntry("🙄", "翻白眼 无语 baiyan eye roll", "笑脸"),
        EmojiKeywordEntry("😬", "尴尬 咬牙 grimace awkward", "笑脸"),
        EmojiKeywordEntry("😮‍💨", "叹气 松口气 累 sigh exhale", "笑脸"),
        EmojiKeywordEntry("😌", "安心 舒心 满足 relieved calm", "笑脸"),
        EmojiKeywordEntry("😔", "失落 难过 sad pensive", "笑脸"),
        EmojiKeywordEntry("😪", "困 瞌睡 流鼻涕 sleepy tired", "笑脸"),
        EmojiKeywordEntry("🤤", "流口水 馋 drool hungry", "笑脸"),
        EmojiKeywordEntry("😴", "睡觉 晚安 呼呼 sleep zzz goodnight", "笑脸"),
        EmojiKeywordEntry("😷", "口罩 生病 感冒 mask sick flu", "笑脸"),
        EmojiKeywordEntry("🤒", "发烧 生病 fever sick thermometer", "笑脸"),
        EmojiKeywordEntry("🤕", "受伤 包扎 hurt bandage injured", "笑脸"),
        EmojiKeywordEntry("🤢", "恶心 想吐 nauseated sick", "笑脸"),
        EmojiKeywordEntry("🤮", "呕吐 吐了 vomit puke", "笑脸"),
        EmojiKeywordEntry("🤧", "打喷嚏 感冒 sneeze tissue", "笑脸"),
        EmojiKeywordEntry("🥵", "热 发烫 hot sweating", "笑脸"),
        EmojiKeywordEntry("🥶", "冷 冻僵 cold freezing", "笑脸"),
        EmojiKeywordEntry("🥴", "晕 醉酒 woozy dizzy drunk", "笑脸"),
        EmojiKeywordEntry("😵", "晕倒 眩晕 dizzy dead", "笑脸"),
        EmojiKeywordEntry("🤯", "炸裂 震撼 脑洞大开 mind blown explode", "笑脸"),
        EmojiKeywordEntry("🤠", "牛仔 酷 cowboy hat", "笑脸"),
        EmojiKeywordEntry("🥳", "派对 庆祝 生日快乐 party celebrate birthday", "笑脸"),
        EmojiKeywordEntry("🥸", "伪装 侦探 disguise glasses", "笑脸"),
        EmojiKeywordEntry("😎", "墨镜 酷 太酷了 cool sunglasses", "笑脸"),
        EmojiKeywordEntry("🤓", "学霸 眼镜 书呆子 nerd geek glasses", "笑脸"),
        EmojiKeywordEntry("🧐", "侦探 审查 monocle inspect", "笑脸"),
        EmojiKeywordEntry("😕", "困惑 不解 confused puzzled", "笑脸"),
        EmojiKeywordEntry("😟", "担心 焦虑 worried concern", "笑脸"),
        EmojiKeywordEntry("😮", "惊讶 哇 wow surprised open", "笑脸"),
        EmojiKeywordEntry("😲", "震惊 吓一跳 shocked astonished", "笑脸"),
        EmojiKeywordEntry("😳", "脸红 害羞 尴尬 flushed blush embarrassed", "笑脸"),
        EmojiKeywordEntry("🥺", "委屈 拜托 可怜 pleading puppy eyes", "笑脸"),
        EmojiKeywordEntry("🥹", "感动 含泪 谢谢 moved touched tears", "笑脸"),
        EmojiKeywordEntry("😢", "哭 伤心 难过 ku cry sad tear", "笑脸"),
        EmojiKeywordEntry("😭", "大哭 崩溃 呜呜呜 ku cry sob loudly", "笑脸"),
        EmojiKeywordEntry("😱", "吓死 尖叫 惊恐 scream horror", "笑脸"),
        EmojiKeywordEntry("😤", "哼 生气 骄傲 hmph triumph steam", "笑脸"),
        EmojiKeywordEntry("😡", "生气 发火 愤怒 angry mad rage", "笑脸"),
        EmojiKeywordEntry("🤬", "骂人 暴怒 swear curse angry", "笑脸"),
        EmojiKeywordEntry("😈", "恶魔 坏笑 devil grin", "笑脸"),
        EmojiKeywordEntry("💀", "骷髅 死了 完蛋 skull dead", "笑脸"),
        EmojiKeywordEntry("💩", "便便 屎 poop shit", "笑脸"),
        EmojiKeywordEntry("🤡", "小丑 clown", "笑脸"),
        EmojiKeywordEntry("👻", "幽灵 鬼 ghost boo", "笑脸"),
        EmojiKeywordEntry("👽", "外星人 alien ufo", "笑脸"),
        EmojiKeywordEntry("🤖", "机器人 AI 人工智能 robot ai bot", "笑脸"),
        EmojiKeywordEntry("🙈", "捂眼 非礼勿视 不看 monkey see no evil", "笑脸"),
        EmojiKeywordEntry("💌", "情书 信封 爱 love letter mail", "笑脸"),
        EmojiKeywordEntry("❤️", "爱心 红心 爱 喜欢 ai aixin heart love red", "笑脸"),
        EmojiKeywordEntry("🩷", "粉心 喜欢 爱心 pink heart", "笑脸"),
        EmojiKeywordEntry("💛", "黄心 爱心 yellow heart", "笑脸"),
        EmojiKeywordEntry("💚", "绿心 环保 爱心 green heart", "笑脸"),
        EmojiKeywordEntry("💙", "蓝心 信任 爱心 blue heart", "笑脸"),
        EmojiKeywordEntry("💜", "紫心 爱心 purple heart", "笑脸"),
        EmojiKeywordEntry("🖤", "黑心 black heart", "笑脸"),
        EmojiKeywordEntry("🤍", "白心 white heart", "笑脸"),
        EmojiKeywordEntry("💔", "心碎 难过 失恋 broken heart", "笑脸"),
        EmojiKeywordEntry("❤️‍🔥", "热恋 激情 燃烧的心 heart on fire", "笑脸"),
        EmojiKeywordEntry("💋", "红唇 亲吻 kiss lips", "笑脸"),
        EmojiKeywordEntry("💯", "一百分 满分 厉害 100 perfect", "笑脸"),
        EmojiKeywordEntry("💥", "爆炸 碰撞 boom explosion", "笑脸"),
        EmojiKeywordEntry("💫", "星星 头晕 闪耀 dizzy star", "笑脸"),
        EmojiKeywordEntry("💦", "汗 水滴 sweat splash", "笑脸"),
        EmojiKeywordEntry("💬", "对话 气泡 说话 chat bubble comment", "笑脸"),
        EmojiKeywordEntry("💤", "睡眠 困 晚安 sleep zzz", "笑脸"),

        // 手势与人物
        EmojiKeywordEntry("👋", "挥手 你好 再见 拜拜 wave hello bye", "手势"),
        EmojiKeywordEntry("✋️", "停 举手 击掌 stop hand raise", "手势"),
        EmojiKeywordEntry("👌", "好的 没问题 收到 ok okay", "手势"),
        EmojiKeywordEntry("🤌", "捏手指 讲究 italian pinch", "手势"),
        EmojiKeywordEntry("🤏", "一点点 很小 pinch tiny little", "手势"),
        EmojiKeywordEntry("✌️", "耶 胜利 剪刀手 peace victory yeah", "手势"),
        EmojiKeywordEntry("🤞", "祈祷 好运 交叉手指 fingers crossed luck", "手势"),
        EmojiKeywordEntry("🫰", "比心 钱钱 finger heart snap", "手势"),
        EmojiKeywordEntry("🤟", "爱你 手势 摇滚 love you rock", "手势"),
        EmojiKeywordEntry("🤘", "摇滚 太棒了 rock on horns", "手势"),
        EmojiKeywordEntry("🤙", "打电话 666 溜了 call me shaka", "手势"),
        EmojiKeywordEntry("👈", "左 指左 left point", "手势"),
        EmojiKeywordEntry("👉", "右 指右 right point", "手势"),
        EmojiKeywordEntry("👆", "上 指上 up point", "手势"),
        EmojiKeywordEntry("👇", "下 指下 down point", "手势"),
        EmojiKeywordEntry("👍", "赞 点赞 棒 好 zan thumbs up like good great", "手势"),
        EmojiKeywordEntry("👎", "踩 差评 不行 thumbs down dislike bad", "手势"),
        EmojiKeywordEntry("✊️", "拳头 加油 握拳 fist power", "手势"),
        EmojiKeywordEntry("👊", "碰拳 出拳 punch bump", "手势"),
        EmojiKeywordEntry("👏", "鼓掌 拍手 厉害 clap applause bravo", "手势"),
        EmojiKeywordEntry("🙌", "欢呼 举双手 万岁 hooray raise hands", "手势"),
        EmojiKeywordEntry("🫶", "双手比心 爱 heart hands love", "手势"),
        EmojiKeywordEntry("🤝", "握手 合作 成交 handshake deal agree", "手势"),
        EmojiKeywordEntry("🙏", "拜托 感谢 谢谢 合十 xiexie please pray thanks", "手势"),
        EmojiKeywordEntry("✍️", "写字 签名 记录 write sign", "手势"),
        EmojiKeywordEntry("💪", "加油 肌肉 力量 jiayou muscle strong", "手势"),
        EmojiKeywordEntry("👀", "看 偷看 盯 关注 eyes look watch", "手势"),
        EmojiKeywordEntry("🧠", "大脑 聪明 思考 brain smart mind", "手势"),
        EmojiKeywordEntry("👨‍💻", "程序员 码农 开发者 电脑 programmer developer coder", "手势"),
        EmojiKeywordEntry("💃", "跳舞 开心 dance party", "手势"),
        EmojiKeywordEntry("🏃", "跑步 冲刺 赶路 run sprint", "手势"),
        EmojiKeywordEntry("🫂", "拥抱 安慰 hug embrace", "手势"),

        // 动物与自然
        EmojiKeywordEntry("🐶", "狗 小狗 汪星人 dog puppy woof", "动物"),
        EmojiKeywordEntry("🐱", "猫 小猫 喵星人 cat kitty meow", "动物"),
        EmojiKeywordEntry("🦊", "狐狸 聪明 fox", "动物"),
        EmojiKeywordEntry("🐼", "熊猫 国宝 可爱 panda bear", "动物"),
        EmojiKeywordEntry("🐰", "兔子 小白兔 rabbit bunny", "动物"),
        EmojiKeywordEntry("🦁", "狮子 厉害 lion king", "动物"),
        EmojiKeywordEntry("🐯", "老虎 虎 tiger", "动物"),
        EmojiKeywordEntry("🐮", "牛 牛逼 厉害 cow", "动物"),
        EmojiKeywordEntry("🐷", "猪 笨猪 可爱 pig", "动物"),
        EmojiKeywordEntry("🐵", "猴子 机灵 monkey", "动物"),
        EmojiKeywordEntry("🐸", "青蛙 frog", "动物"),
        EmojiKeywordEntry("🐧", "企鹅 腾讯 penguin", "动物"),
        EmojiKeywordEntry("🕊️", "鸽子 和平 放鸽子 dove peace", "动物"),
        EmojiKeywordEntry("🦆", "鸭子 duck", "动物"),
        EmojiKeywordEntry("🦉", "猫头鹰 熬夜 owl night", "动物"),
        EmojiKeywordEntry("🐉", "龙 中国龙 dragon", "动物"),
        EmojiKeywordEntry("🐳", "鲸鱼 whale", "动物"),
        EmojiKeywordEntry("🐬", "海豚 dolphin", "动物"),
        EmojiKeywordEntry("🐟", "鱼 摸鱼 fish", "动物"),
        EmojiKeywordEntry("🦋", "蝴蝶 butterfly", "动物"),
        EmojiKeywordEntry("🐝", "蜜蜂 勤劳 bee honey", "动物"),
        EmojiKeywordEntry("🐛", "虫子 bug", "动物"),
        EmojiKeywordEntry("🌸", "樱花 春天 花 sakura cherry blossom flower", "动物"),
        EmojiKeywordEntry("🌹", "玫瑰 浪漫 爱情 rose flower romance", "动物"),
        EmojiKeywordEntry("🌻", "向日葵 阳光 开心 sunflower sun", "动物"),
        EmojiKeywordEntry("🍀", "四叶草 幸运 clover luck", "动物"),
        EmojiKeywordEntry("🌵", "仙人掌 沙漠 cactus", "动物"),
        EmojiKeywordEntry("🍁", "枫叶 秋天 maple leaf autumn", "动物"),

        // 食物与饮品
        EmojiKeywordEntry("🍎", "苹果 水果 手机 apple fruit", "食物"),
        EmojiKeywordEntry("🍉", "西瓜 夏天 吃瓜 watermelon melon", "食物"),
        EmojiKeywordEntry("🍓", "草莓 甜 strawberry", "食物"),
        EmojiKeywordEntry("🍑", "桃子 水蜜桃 peach", "食物"),
        EmojiKeywordEntry("🍋", "柠檬 酸 羡慕 lemon sour", "食物"),
        EmojiKeywordEntry("🍌", "香蕉 banana", "食物"),
        EmojiKeywordEntry("🥑", "牛油果 健康 avocado", "食物"),
        EmojiKeywordEntry("🍕", "披萨 快餐 pizza", "食物"),
        EmojiKeywordEntry("🍔", "汉堡 快餐 burger hamburger", "食物"),
        EmojiKeywordEntry("🍟", "薯条 fries", "食物"),
        EmojiKeywordEntry("🍜", "拉面 面条 吃饭 noodles ramen", "食物"),
        EmojiKeywordEntry("🍚", "米饭 干饭 rice meal", "食物"),
        EmojiKeywordEntry("🍣", "寿司 日料 sushi", "食物"),
        EmojiKeywordEntry("🥟", "饺子 过年 dumpling", "食物"),
        EmojiKeywordEntry("🍗", "鸡腿 吃肉 chicken leg meat", "食物"),
        EmojiKeywordEntry("🍰", "蛋糕 生日 甜品 cake birthday dessert", "食物"),
        EmojiKeywordEntry("🎂", "生日蛋糕 庆祝 生日快乐 birthday cake", "食物"),
        EmojiKeywordEntry("🍫", "巧克力 甜 chocolate", "食物"),
        EmojiKeywordEntry("🍦", "冰淇淋 雪糕 夏天 ice cream", "食物"),
        EmojiKeywordEntry("☕", "咖啡 提神 办公 喝咖啡 kafei coffee cafe espresso", "食物"),
        EmojiKeywordEntry("🍵", "茶 绿茶 喝茶 tea matcha", "食物"),
        EmojiKeywordEntry("🧋", "奶茶 珍珠奶茶 喝奶茶 naicha boba milk tea", "食物"),
        EmojiKeywordEntry("🍺", "啤酒 干杯 喝酒 beer cheers", "食物"),
        EmojiKeywordEntry("🍻", "干杯 聚会 庆祝 cheers beer party", "食物"),
        EmojiKeywordEntry("🍷", "红酒 葡萄酒 wine", "食物"),
        EmojiKeywordEntry("🥂", "香槟 庆祝 干杯 champagne toast", "食物"),

        // 旅行与交通/天气
        EmojiKeywordEntry("🚗", "汽车 开车 出行 car drive", "旅行"),
        EmojiKeywordEntry("🚕", "出租车 打车 taxi cab", "旅行"),
        EmojiKeywordEntry("🚌", "公交车 巴士 bus", "旅行"),
        EmojiKeywordEntry("🚄", "高铁 火车 动车 train rail", "旅行"),
        EmojiKeywordEntry("✈️", "飞机 出差 旅游 航班 airplane flight travel", "旅行"),
        EmojiKeywordEntry("🚀", "火箭 起飞 发射 冲 rocket launch", "旅行"),
        EmojiKeywordEntry("🏠", "家 房子 回家 home house", "旅行"),
        EmojiKeywordEntry("🏢", "公司 写字楼 上班 office company building", "旅行"),
        EmojiKeywordEntry("🏥", "医院 看病 hospital", "旅行"),
        EmojiKeywordEntry("☀️", "太阳 晴天 阳光 sun sunny bright", "旅行"),
        EmojiKeywordEntry("🌙", "月亮 晚安 夜晚 moon night", "旅行"),
        EmojiKeywordEntry("⭐", "星星 收藏 好评 star favorite", "旅行"),
        EmojiKeywordEntry("🌟", "闪亮 星星 精彩 glowing star", "旅行"),
        EmojiKeywordEntry("⚡", "闪电 雷电 快 充电 lightning bolt fast electric", "旅行"),
        EmojiKeywordEntry("🔥", "火 热门 厉害 着火 huo fire hot lit", "旅行"),
        EmojiKeywordEntry("💧", "水 水滴 water drop", "旅行"),
        EmojiKeywordEntry("❄️", "雪 雪花 冬天 冷 snow winter cold", "旅行"),
        EmojiKeywordEntry("🌈", "彩虹 美好 rainbow", "旅行"),
        EmojiKeywordEntry("☔", "下雨 雨伞 rain umbrella", "旅行"),

        // 活动与庆祝
        EmojiKeywordEntry("🎉", "庆祝 礼花 恭喜 派对 party celebrate congrats confetti", "活动"),
        EmojiKeywordEntry("🎊", "彩带 庆祝 celebration party", "活动"),
        EmojiKeywordEntry("🎁", "礼物 红包 惊喜 gift present", "活动"),
        EmojiKeywordEntry("🏆", "奖杯 冠军 第一 胜利 trophy win champion", "活动"),
        EmojiKeywordEntry("🥇", "金牌 第一名 gold medal", "活动"),
        EmojiKeywordEntry("⚽", "足球 运动 soccer football", "活动"),
        EmojiKeywordEntry("🏀", "篮球 运动 basketball", "活动"),
        EmojiKeywordEntry("🎮", "游戏 手柄 打游戏 game gaming controller", "活动"),
        EmojiKeywordEntry("🎵", "音乐 歌 music note song", "活动"),
        EmojiKeywordEntry("🎶", "旋律 唱歌 音乐 music notes", "活动"),
        EmojiKeywordEntry("🎨", "画画 艺术 设计 art paint design", "活动"),
        EmojiKeywordEntry("📸", "拍照 相机 摄影 camera photo", "活动"),

        // 物品与工具
        EmojiKeywordEntry("📱", "手机 电话 移动设备 phone mobile smartphone", "物品"),
        EmojiKeywordEntry("💻", "电脑 笔记本 办公 写代码 diannao laptop computer macbook pc", "物品"),
        EmojiKeywordEntry("⌨️", "键盘 打字 输入法 keyboard typing", "物品"),
        EmojiKeywordEntry("🖥️", "显示器 台式机 desktop monitor", "物品"),
        EmojiKeywordEntry("🎧", "耳机 听歌 headphone audio", "物品"),
        EmojiKeywordEntry("🔋", "电池 电量 续航 battery power", "物品"),
        EmojiKeywordEntry("🔌", "充电 插头 电源 plug power", "物品"),
        EmojiKeywordEntry("💡", "灯泡 灵感 主意 创意 idea bulb light", "物品"),
        EmojiKeywordEntry("📚", "书 学习 阅读 知识 books study read", "物品"),
        EmojiKeywordEntry("📝", "笔记 文档 记录 写 note memo write", "物品"),
        EmojiKeywordEntry("📅", "日历 日期 计划 calendar date schedule", "物品"),
        EmojiKeywordEntry("⏰", "闹钟 提醒 时间 准时 alarm clock time", "物品"),
        EmojiKeywordEntry("🔍", "搜索 查找 放大镜 search find", "物品"),
        EmojiKeywordEntry("🔑", "钥匙 密码 密钥 关键 key password secret", "物品"),
        EmojiKeywordEntry("🔒", "锁 隐私 安全 加密 lock privacy security", "物品"),
        EmojiKeywordEntry("🔓", "解锁 开放 unlock open", "物品"),
        EmojiKeywordEntry("💰", "钱 红包 暴富 工资 money bag rich cash", "物品"),
        EmojiKeywordEntry("💸", "花钱 飞走的钱 消费 spending cash", "物品"),
        EmojiKeywordEntry("💳", "银行卡 信用卡 支付 card credit payment", "物品"),
        EmojiKeywordEntry("✉️", "邮件 邮箱 信封 email mail letter", "物品"),
        EmojiKeywordEntry("📦", "快递 包裹 打包 发货 package box delivery", "物品"),
        EmojiKeywordEntry("🛠️", "工具 维修 设置 tools settings fix", "物品"),
        EmojiKeywordEntry("⚙️", "设置 齿轮 配置 settings gear config", "物品"),
        EmojiKeywordEntry("🗑️", "垃圾桶 删除 清空 trash delete", "物品"),
        EmojiKeywordEntry("📌", "图钉 置顶 固定 pin", "物品"),
        EmojiKeywordEntry("📎", "回形针 附件 clip attachment", "物品"),

        // 符号与标记
        EmojiKeywordEntry("✅", "完成 对勾 确认 通过 check done ok pass yes", "符号"),
        EmojiKeywordEntry("❌", "错误 叉 取消 失败 cross wrong no fail cancel", "符号"),
        EmojiKeywordEntry("⚠️", "警告 注意 小心 风险 warning alert caution", "符号"),
        EmojiKeywordEntry("❓", "问号 疑问 什么 question what", "符号"),
        EmojiKeywordEntry("❗", "感叹号 重要 注意 exclamation important", "符号"),
        EmojiKeywordEntry("⭕", "圈 对 正确 circle ok", "符号"),
        EmojiKeywordEntry("🚫", "禁止 不允许 屏蔽 forbid ban no", "符号"),
        EmojiKeywordEntry("♻️", "循环 回收 环保 recycle loop", "符号"),
        EmojiKeywordEntry("✨", "闪亮 AI 智能 星光 特效 sparkle ai magic clean", "符号"),
        EmojiKeywordEntry("➡️", "向右 下一步 arrow right next", "符号"),
        EmojiKeywordEntry("⬅️", "向左 返回 arrow left back", "符号"),
        EmojiKeywordEntry("⬆️", "向上 提升 arrow up", "符号"),
        EmojiKeywordEntry("⬇️", "向下 下降 arrow down", "符号"),
        EmojiKeywordEntry("🔄", "刷新 重试 同步 refresh reload sync", "符号"),
        EmojiKeywordEntry("➕", "加 添加 新增 plus add", "符号"),
        EmojiKeywordEntry("➖", "减 减少 minus remove", "符号"),
        EmojiKeywordEntry("🇨🇳", "中国 国旗 祖国 china cn flag", "符号"),
    )

    private val categoryEnglishAliases = mapOf(
        "笑脸" to "smiley face emotion love heart",
        "手势" to "hand gesture people person",
        "动物" to "animal nature pet flower",
        "食物" to "food drink meal coffee fruit",
        "旅行" to "travel car plane weather sky",
        "活动" to "activity sport game party music",
        "物品" to "object tool phone computer office",
        "符号" to "symbol sign check arrow flag",
    )

    fun search(query: String, maxResults: Int = 48): List<String> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return emptyList()
        val terms = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<String, Int>>()
        val seen = HashSet<String>()

        for (entry in entries) {
            val haystack = "${entry.keywords} ${entry.category} ${categoryEnglishAliases[entry.category].orEmpty()} ${entry.emoji}".lowercase()
            if (terms.all { term -> term in haystack }) {
                var rank = 0
                if (terms.any { t -> entry.emoji == t }) rank += 100
                if (entry.keywords.lowercase().split(' ').any { kw -> kw.startsWith(terms.first()) }) rank += 20
                if (seen.add(entry.emoji)) scored.add(entry.emoji to rank)
            }
        }

        // 兜底匹配分类名或任意内置分类文字本身
        if (scored.size < maxResults) {
            for (cat in EmojiData.categories) {
                val catMeta = "${cat.name} ${categoryEnglishAliases[cat.name].orEmpty()}".lowercase()
                if (terms.all { it in catMeta }) {
                    for (e in cat.emojis) {
                        if (seen.add(e)) scored.add(e to 1)
                        if (scored.size >= maxResults) break
                    }
                }
            }
        }

        return scored
            .sortedByDescending { it.second }
            .take(maxResults.coerceAtLeast(1))
            .map { it.first }
    }
}
