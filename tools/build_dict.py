#!/usr/bin/env python3
"""Build Jeyboard dictionary asset from CC-CEDICT (CC BY-SA 4.0) + jieba freq (MIT).
Output TSV sorted by pinyin: pinyin \t initials \t word \t gloss \t freq
"""
import gzip, re, sys, math
from collections import defaultdict

CEDICT = "/tmp/jeydict/cedict.gz"
JIEBA = "/tmp/jeydict/jieba.txt"
OUT = "/home/hatch/workspace/jeyboard/app/src/main/assets/dict.tsv"

# Manual gloss overrides for very common words (natural, learner-friendly).
OVERRIDES = {
 "你好":"hello","谢谢":"thanks","我":"I / me","你":"you","他":"he / him","她":"she / her",
 "我们":"we / us","你们":"you (plural)","他们":"they / them","学习":"study","朋友":"friend",
 "电脑":"computer","手机":"phone","键盘":"keyboard","英语":"English","中文":"Chinese",
 "今天":"today","明天":"tomorrow","昨天":"yesterday","工作":"work","学校":"school",
 "吃饭":"eat","睡觉":"sleep","老师":"teacher","学生":"student","家":"home","人":"person",
 "好":"good","不好":"not good","是":"is / yes","不":"no / not","没":"not have","有":"have",
 "在":"at / in","了":"(done)","吗":"(question)","呢":"(question)","吧":"(suggestion)",
 "的":"(of)","和":"and","也":"also","都":"all","很":"very","太":"too","真":"really",
 "想":"want / think","要":"want / need","可以":"can / may","会":"will / can","能":"can",
 "去":"go","来":"come","看":"look / watch","听":"listen","说":"speak","读":"read",
 "写":"write","买":"buy","卖":"sell","吃":"eat","喝":"drink","走":"walk","跑":"run",
 "坐":"sit","站":"stand","开":"open","关":"close","爱":"love","喜欢":"like",
 "知道":"know","觉得":"feel / think","希望":"hope","需要":"need","开始":"start",
 "结束":"finish","现在":"now","时间":"time","早上":"morning","晚上":"evening",
 "中午":"noon","下午":"afternoon","上午":"morning","今年":"this year","去年":"last year",
 "明年":"next year","这里":"here","那里":"there","哪里":"where","什么":"what",
 "为什么":"why","怎么":"how","怎么样":"how is it","多少":"how much","几个":"how many",
 "谁":"who","哪个":"which","这个":"this","那个":"that","这些":"these","那些":"those",
 "一个":"one","一起":"together","一下":"a moment","一点":"a little","很多":"many",
 "少":"few / little","大":"big","小":"small","新":"new","旧":"old","快":"fast",
 "慢":"slow","早":"early","晚":"late","忙":"busy","累":"tired","饿":"hungry",
 "渴":"thirsty","高兴":"happy","快乐":"happy","难过":"sad","生气":"angry",
 "漂亮":"beautiful","好看":"good-looking","好吃":"delicious","好听":"nice to hear",
 "难":"difficult","容易":"easy","重要":"important","方便":"convenient","便宜":"cheap",
 "贵":"expensive","钱":"money","买东西":"go shopping","商店":"shop","超市":"supermarket",
 "饭店":"restaurant","医院":"hospital","银行":"bank","公司":"company","办公室":"office",
 "房间":"room","桌子":"table","椅子":"chair","书":"book","水":"water","茶":"tea",
 "咖啡":"coffee","啤酒":"beer","米饭":"rice","面条":"noodles","水果":"fruit",
 "苹果":"apple","香蕉":"banana","猫":"cat","狗":"dog","天气":"weather","下雨":"rain",
 "晴天":"sunny day","冷":"cold","热":"hot","暖和":"warm","凉快":"cool",
 "中国":"China","北京":"Beijing","上海":"Shanghai","美国":"America","英国":"England",
 "日本":"Japan","韩国":"Korea","汉语":"Chinese language","英文":"English",
 "单词":"word","句子":"sentence","问题":"question / problem","回答":"answer",
 "考试":"exam","作业":"homework","课":"lesson / class","上课":"have class",
 "下课":"class over","上班":"go to work","下班":"get off work","回家":"go home",
 "起床":"get up","洗澡":"take a shower","刷牙":"brush teeth","跑步":"run / jog",
 "运动":"exercise","音乐":"music","电影":"movie","游戏":"game","照片":"photo",
 "视频":"video","电话":"telephone","号码":"number","地址":"address","名字":"name",
 "生日":"birthday","礼物":"gift","节日":"festival","新年":"New Year","春节":"Spring Festival",
 "周末":"weekend","星期":"week","小时":"hour","分钟":"minute","秒":"second",
 "早上好":"good morning","晚安":"good night","再见":"goodbye","对不起":"sorry",
 "没关系":"it's okay","没问题":"no problem","不好意思":"excuse me / sorry",
 "请":"please","欢迎":"welcome","恭喜":"congratulations","加油":"keep going",
 "好的":"okay","行":"okay / fine","对":"correct / right","错":"wrong",
 "等一下":"wait a moment","稍等":"wait a moment","马上":"right away",
 "已经":"already","还":"still / yet","再":"again","又":"again","就":"just / then",
 "才":"only then","因为":"because","所以":"so / therefore","但是":"but","如果":"if",
 "虽然":"although","或者":"or","还是":"or / still","然后":"then","以后":"later",
 "以前":"before","最近":"recently","常常":"often","有时":"sometimes","总是":"always",
 "从来":"ever / always","可能":"maybe / possible","应该":"should","必须":"must",
 "让":"let / make","给":"give","帮":"help","帮忙":"help","找":"look for","等":"wait",
 "送":"send / give","拿":"take / hold","放":"put","用":"use","做":"do / make",
 "打":"hit / play","玩":"play","笑":"laugh / smile","哭":"cry","唱歌":"sing",
 "跳舞":"dance","游泳":"swim","开车":"drive","坐车":"take a bus/car","走路":"walk",
 "飞机":"airplane","火车":"train","汽车":"car","公交车":"bus","地铁":"subway",
 "自行车":"bicycle","路":"road","桥":"bridge","山":"mountain","河":"river","海":"sea",
 "花":"flower","树":"tree","太阳":"sun","月亮":"moon","星星":"star","云":"cloud",
 "雪":"snow","风":"wind","春":"spring","夏":"summer","秋":"autumn","冬":"winter",
 "爸爸":"dad","妈妈":"mom","哥哥":"elder brother","姐姐":"elder sister",
 "弟弟":"younger brother","妹妹":"younger sister","孩子":"child","儿子":"son",
 "女儿":"daughter","丈夫":"husband","妻子":"wife","男朋友":"boyfriend","女朋友":"girlfriend",
 "先生":"Mr. / sir","小姐":"Miss","女士":"lady","同学":"classmate","同事":"colleague",
 "老板":"boss","医生":"doctor","护士":"nurse","警察":"police","司机":"driver",
 "头":"head","眼睛":"eye","耳朵":"ear","鼻子":"nose","嘴":"mouth","手":"hand",
 "脚":"foot","身体":"body","心":"heart","头发":"hair","脸":"face",
 "红色":"red","蓝色":"blue","绿色":"green","黄色":"yellow","黑色":"black",
 "白色":"white","粉色":"pink","颜色":"color","衣服":"clothes","鞋":"shoes",
 "帽子":"hat","眼镜":"glasses","包":"bag","钥匙":"key","门":"door","窗户":"window",
 "床":"bed","灯":"lamp / light","电视":"TV","空调":"air conditioner","冰箱":"fridge",
 "洗衣机":"washing machine","网络":"internet","网站":"website","软件":"software",
 "应用":"app","账号":"account","密码":"password","消息":"message","邮件":"email",
 "输入法":"input method","打字":"type","候选":"candidate","常用语":"common phrases",
 "剪贴板":"clipboard","复制":"copy","粘贴":"paste","删除":"delete","保存":"save",
 "设置":"settings","打开":"open","关闭":"close","完成":"done / finish","取消":"cancel",
 "确定":"confirm","选择":"choose","搜索":"search","下载":"download","上传":"upload",
 "分享":"share","关注":"follow","点赞":"like (tap)","评论":"comment","发布":"publish",
 "直播":"live stream","外卖":"food delivery","快递":"express delivery","支付":"pay",
 "付款":"payment","收款":"receive payment","红包":"red envelope","转账":"transfer money",
 "健康":"health","生病":"get sick","感冒":"catch a cold","发烧":"have a fever",
 "疼":"pain / ache","药":"medicine","休息":"rest","锻炼":"exercise","减肥":"lose weight",
 "努力":"work hard","成功":"succeed","失败":"fail","机会":"chance","梦想":"dream",
 "未来":"future","生活":"life","世界":"world","社会":"society","文化":"culture",
 "历史":"history","科学":"science","技术":"technology","经济":"economy","教育":"education",
 "环境":"environment","自然":"nature","动物":"animal","植物":"plant","食物":"food",
 "安全":"safe / safety","危险":"danger","小心":"be careful","注意":"pay attention",
 "认真":"serious / careful","努力学习":"study hard","天天向上":"progress every day",
 "我爱你":"I love you","想你":"miss you","爱你":"love you","辛苦了":"thanks for your hard work",
 "没事":"it's fine","放心":"rest assured","别担心":"don't worry","慢慢来":"take your time",
 "听不懂":"don't understand (hearing)","看不懂":"don't understand (reading)",
 "我不懂":"I don't understand","再说一遍":"say it again","什么意思":"what does it mean",
 "怎么读":"how to read it","里":"inside","时":"time","外":"outside","上":"up / on","下":"down","前":"front / before",
 "后":"back / after","左":"left","右":"right","东":"east","南":"south","西":"west","北":"north",
 "国":"country","天":"day / sky","地":"earth / ground","年":"year","月":"month / moon",
 "日":"day / sun","分":"minute / divide","点":"o'clock / point","半":"half","两":"two",
 "几":"how many / few","每":"every","各":"each","别":"don't / other","刚":"just now",
 "正":"just / exactly","已":"already","未":"not yet","将":"will","被":"(passive marker)",
 "把":"(object marker)","对":"to / correct","从":"from","到":"to / arrive","向":"towards",
 "跟":"with / follow","比":"than / compare","离":"away from","往":"towards","朝":"towards",
 "经过":"pass by","通过":"through / pass","为了":"for / in order to","关于":"about",
 "对于":"regarding","除了":"except / besides","之间":"between","以上":"above / over",
 "以下":"below / under","之":"of / it","者":"person who","所":"place / that which",
 "行":"okay / fine","长":"long","还":"still / yet","都":"all","得":"obtain / get",
 "着":"(action in progress)","重":"heavy","乐":"happy","发":"send out / hair",
 "干":"do / dry","为":"for / as","应":"should / answer","当":"when / act as",
 "教":"teach","觉":"sleep / feel","空":"empty / sky","难":"difficult","便":"then / convenient",
 "更":"more / even","差":"difference / poor","调":"adjust / tune","散":"scatter / loose",
 "系":"system / tie","累":"tired","载":"carry / load","薄":"thin","泊":"park / moor",
"东西":"thing / stuff","些":"some","个":"(measure word)","位":"(measure word for people)","只":"only / just","还":"still / yet","怎么说":"how to say it","怎么写":"how to write it",
}
FREQ_BOOST = {"你好":30000,"谢谢":30000,"学习":20000,"朋友":20000,"手机":20000,
 "电脑":15000,"键盘":8000,"英语":15000,"中文":15000,"今天":30000,"明天":30000,
 "工作":25000,"学校":25000,"吃饭":15000,"睡觉":15000,"好的":25000,"没问题":12000,
 "晚安":10000,"早上好":10000,"加油":10000,"东西":25000,"时间":30000,"问题":30000,"行":20000,"长":20000,"还":25000,"都":25000,"得":20000,"着":20000,"地":20000,"的":40000,"重":15000,"乐":12000,"为":20000,"应":12000,"当":20000,"教":12000,"难":12000,"更":20000,"系":12000}
# Extra entries possibly missing from CEDICT: word, pinyin, initials, gloss, freq
EXTRA = [
 ("我爱","woai","wa","love", 5000),
 ("好的","haode","hd","okay", 20000),
 ("没问题","meiwenti","mwt","no problem", 8000),
 ("不好意思","buhaoyisi","bhys","excuse me / sorry", 8000),
 ("晚安","wanan","wa","good night", 6000),
 ("早上好","zaoshanghao","zsh","good morning", 6000),
 ("等一下","dengyixia","dyx","wait a moment", 8000),
 ("辛苦了","xinkule","xkl","thanks for your hard work", 4000),
 ("没事","meishi","ms","it's fine", 9000),
 ("加油","jiayou","jy","keep going", 6000),
 ("剪贴板","jiantieban","jtb","clipboard", 2000),
 ("输入法","shurufa","srf","input method", 3000),
 ("常用语","changyongyu","cyy","common phrases", 2000),
 ("候选","houxuan","hx","candidate", 3000),
 ("外卖","waimai","wm","food delivery", 6000),
 ("点赞","dianzan","dz","like (tap)", 4000),
 ("红包","hongbao","hb","red envelope", 6000),
 ("转账","zhuanzhang","zz","transfer money", 5000),
 ("账号","zhanghao","zh","account", 6000),
 ("打字","dazi","dz","type", 4000),
 ("键盘","jianpan","jp","keyboard", 6000),
]

def clean_gloss(senses):
    for s in senses:
        s = s.strip()
        if not s: continue
        low = s.lower()
        if low.startswith(("cl:", "variant of", "old variant", "see ", "abbr.", "surname",
                           "used in", "(bound form)", "also written", "also pr.",
                           "taiwan pr.", "japanese variant", "erhua variant")):
            continue
        # drop parentheticals and bracket refs
        s = re.sub(r"\([^)]*\)", "", s)
        s = re.sub(r"\[[^\]]*\]", "", s)
        s = s.strip(" ;,")
        if not s: continue
        if re.search(r"[一-鿿]", s):  # gloss containing Chinese -> skip sense
            continue
        # first segment before ';'
        if ";" in s:
            first = s.split(";")[0].strip()
            if len(first) >= 2:
                s = first
        s = re.sub(r"\s+", " ", s).strip()
        if s.lower().startswith("to ") and len(s) > 3:
            s = s[3:]
        s = re.sub(r"\bsb's\b", "someone's", s)
        s = re.sub(r"\bsb\b", "someone", s)
        s = re.sub(r"\bsth\b", "something", s)
        if s.lower().startswith("classifier"):
            s = "measure word"
        s = s.strip(" .,;")
        if len(s) < 1: continue
        if len(s) > 44:
            cut = s[:44].rsplit(" ", 1)[0]
            s = cut.strip(" .,;")
        if s and s[0].islower() or s:
            return s
    return None

def main():
    freq = {}
    with open(JIEBA, encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split(" ")
            if len(parts) >= 2 and parts[1].isdigit():
                w, n = parts[0], int(parts[1])
                if n > freq.get(w, 0):
                    freq[w] = n
    print("jieba words:", len(freq), file=sys.stderr)

    entries = {}  # (word, pinyin) -> [initials, gloss, freq, order]
    order_counter = [0]
    pat = re.compile(r"^(\S+) (\S+) \[([^\]]+)\] /(.+)/\s*$")
    skipped = 0
    with gzip.open(CEDICT, "rt", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"): continue
            m = pat.match(line)
            if not m: continue
            trad, simp, py, defs = m.groups()
            if not (1 <= len(simp) <= 8): skipped += 1; continue
            if not re.fullmatch(r"[一-鿿]+", simp): skipped += 1; continue
            syllables = []
            ok = True
            for tok in py.split(" "):
                t = tok.lower().replace("u:", "v").replace("'", "")
                t = re.sub(r"[1-5]$", "", t)
                if not re.fullmatch(r"[a-z]+", t): ok = False; break
                syllables.append(t)
            if not ok or not syllables: skipped += 1; continue
            pinyin = "".join(syllables)
            if len(pinyin) > 40: continue
            initials = "".join(s[0] for s in syllables)
            gloss = OVERRIDES.get(simp) or clean_gloss(defs.split("/"))
            if not gloss: skipped += 1; continue
            fr = freq.get(simp, 30 if len(simp) == 1 else 3)
            key = (simp, pinyin)
            if key in entries:
                # keep higher freq / existing gloss; prefer override gloss
                if simp in OVERRIDES:
                    entries[key][1] = OVERRIDES[simp]
                entries[key][2] = max(entries[key][2], fr)
            else:
                entries[key] = [initials, gloss, fr, order_counter[0]]; order_counter[0] += 1
    # cap readings per word at 4 (keep highest freq, then shortest pinyin)
    by_word = defaultdict(list)
    for (w, p), v in entries.items():
        by_word[w].append((p, v))
    final = []
    for w, lst in by_word.items():
        lst.sort(key=lambda x: x[1][3])  # CEDICT order: first reading is main
        for n, (p, v) in enumerate(lst[:4]):
            fr = v[2] if n == 0 else max(3, v[2] // 6)
            final.append((p, v[0], w, v[1], fr))
    have = {(w, p) for p, i, w, g, fr in final}
    for w, p, i, g, fr in EXTRA:
        if (w, p) not in have:
            final.append((p, i, w, g, fr))
    # apply overrides + freq floor for override words so they rank well
    out = []
    for p, i, w, g, fr in final:
        if w in OVERRIDES:
            g = OVERRIDES[w]
            fr = max(fr, 2000)
        fr = max(fr, FREQ_BOOST.get(w, 0))
        out.append((p, i, w, g, fr))
    out.sort(key=lambda x: (x[0], -x[4], x[2]))
    with open(OUT, "w", encoding="utf-8") as f:
        for p, i, w, g, fr in out:
            g = g.replace("\t", " ").replace("\n", " ")
            f.write(f"{p}\t{i}\t{w}\t{g}\t{fr}\n")
    print("entries:", len(out), "skipped:", skipped, file=sys.stderr)
    lens = defaultdict(int)
    for p, i, w, g, fr in out: lens[len(w)] += 1
    print("by word length:", dict(sorted(lens.items())), file=sys.stderr)

if __name__ == "__main__":
    main()
