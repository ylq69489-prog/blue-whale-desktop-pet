package com.ylq.bluewhalepet

data class QuizQuestion(
    val question: String,
    val options: List<String>,
    val correctIndex: Int
)

object QuizQuestions {

    val all: List<QuizQuestion> = listOf(
        // 科学
        QuizQuestion("水的化学式是什么？", listOf("CO2", "H2O", "O2", "NaCl"), 1),
        QuizQuestion("地球绕太阳一圈大约需要多久？", listOf("一天", "一个月", "一年", "十年"), 2),
        QuizQuestion("光在真空中的速度大约是每秒多少公里？", listOf("3千公里", "3万公里", "30万公里", "300万公里"), 2),
        QuizQuestion("植物光合作用主要吸收什么气体？", listOf("氧气", "二氧化碳", "氮气", "氢气"), 1),
        QuizQuestion("人体最大的器官是什么？", listOf("心脏", "肝脏", "皮肤", "肺"), 2),
        QuizQuestion("月亮本身会发光吗？", listOf("会", "不会，它反射太阳光", "只有满月时会", "只有冬天会"), 1),
        QuizQuestion("哪种状态下水分子排列最整齐？", listOf("水蒸气", "液态水", "冰", "都一样"), 2),
        QuizQuestion("声音在真空中能传播吗？", listOf("能", "不能", "只能传一半", "看温度"), 1),
        // 地理
        QuizQuestion("中国最长的河流是哪一条？", listOf("黄河", "长江", "珠江", "淮河"), 1),
        QuizQuestion("世界上面积最大的国家是哪个？", listOf("中国", "美国", "俄罗斯", "加拿大"), 2),
        QuizQuestion("撒哈拉沙漠位于哪个洲？", listOf("亚洲", "非洲", "南美洲", "大洋洲"), 1),
        QuizQuestion("珠穆朗玛峰位于哪条山脉？", listOf("昆仑山脉", "天山山脉", "喜马拉雅山脉", "祁连山脉"), 2),
        QuizQuestion("中国的首都是哪里？", listOf("上海", "北京", "广州", "西安"), 1),
        QuizQuestion("太平洋、大西洋、印度洋、北冰洋中最小的是？", listOf("太平洋", "大西洋", "印度洋", "北冰洋"), 3),
        QuizQuestion("黄河最终流入哪个海？", listOf("渤海", "黄海", "东海", "南海"), 0),
        QuizQuestion("日本的首都是哪里？", listOf("大阪", "京都", "东京", "名古屋"), 2),
        // 历史文化
        QuizQuestion("中国历史上第一个皇帝是谁？", listOf("汉武帝", "秦始皇", "唐太宗", "康熙"), 1),
        QuizQuestion("《西游记》的作者是谁？", listOf("罗贯中", "施耐庵", "吴承恩", "曹雪芹"), 2),
        QuizQuestion("造纸术的改进者是谁？", listOf("毕昇", "蔡伦", "张衡", "祖冲之"), 1),
        QuizQuestion("端午节是为了纪念哪位诗人？", listOf("李白", "杜甫", "屈原", "苏轼"), 2),
        QuizQuestion("故宫位于哪座城市？", listOf("南京", "北京", "西安", "洛阳"), 1),
        QuizQuestion("活字印刷术是谁发明的？", listOf("蔡伦", "毕昇", "沈括", "郭守敬"), 1),
        // 动物自然
        QuizQuestion("蓝鲸是世界上最大的什么？", listOf("鱼类", "哺乳动物", "爬行动物", "鸟类"), 1),
        QuizQuestion("大熊猫最爱吃的食物是什么？", listOf("竹子", "胡萝卜", "鱼", "玉米"), 0),
        QuizQuestion("企鹅主要生活在哪个地区？", listOf("北极", "南极", "赤道", "沙漠"), 1),
        QuizQuestion("蝙蝠靠什么来辨别方向？", listOf("眼睛", "回声定位", "嗅觉", "磁场"), 1),
        QuizQuestion("哪种动物被称为“沙漠之舟”？", listOf("马", "骆驼", "驴", "羊"), 1),
        QuizQuestion("鲸鱼用什么呼吸？", listOf("鳃", "肺", "皮肤", "触须"), 1),
        QuizQuestion("蜜蜂采蜜时顺便帮花朵做了什么？", listOf("浇水", "传粉", "施肥", "除虫"), 1),
        // 数学生活
        QuizQuestion("12 × 8 等于多少？", listOf("86", "96", "106", "88"), 1),
        QuizQuestion("一个三角形内角和是多少度？", listOf("90度", "180度", "270度", "360度"), 1),
        QuizQuestion("一年中大月（31天）有几个？", listOf("5个", "6个", "7个", "8个"), 2),
        QuizQuestion("100 的一半再加 25 等于多少？", listOf("50", "75", "100", "125"), 1),
        QuizQuestion("一小时有多少秒？", listOf("600秒", "3600秒", "6000秒", "36000秒"), 1),
        QuizQuestion("正方形有几条对称轴？", listOf("2条", "3条", "4条", "无数条"), 2),
        QuizQuestion("冰水混合物的温度大约是多少？", listOf("0℃", "10℃", "-10℃", "100℃"), 0)
    )
}
