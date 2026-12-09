// Чистая логика приложения Chat: без Api, поэтому `cargo test` гоняет её на компьютере.
//
// Экран: меню предметов -> ввод вопроса (клавиатура сверху, тач-пад снизу) -> ответ страницами.
// У часов нет событий движения пальца, только касание в точке (TOUCH_DOWN), поэтому тач-пад работает
// так: касание в нижней зоне вводит ту клавишу, которая находится в том же месте клавиатуры сверху.
// Шрифт часов: только ASCII и кириллица, поэтому на клавишах только они.
//
// Протокол с телефоном (каждое сообщение до 128 байт):
//   часы -> телефон:  "r2Q" + номер предмета (1 байт) + текст вопроса (UTF-8, до 120 байт)
//   телефон -> часы:  "r2B" (начало ответа), "r2D" + до 120 байт текста, "r2E" (конец)

pub const SUBJECTS: [&str; 9] = [
    "Алгебра",
    "Геометрия",
    "Физика",
    "Химия",
    "Биология",
    "Русский",
    "Литература",
    "История",
    "Английский",
];

// ---------------------------------------------------------------- меню
pub const MENU_Y0: i32 = 44;
pub const MENU_H: i32 = 40;
pub const MENU_X0: i32 = 110;
pub const MENU_W: i32 = 246;

/// Номер предмета, по которому коснулись экрана меню.
pub fn menu_hit(y: i32) -> Option<usize> {
    if y < MENU_Y0 {
        return None;
    }
    let i = ((y - MENU_Y0) / MENU_H) as usize;
    if i < SUBJECTS.len() {
        Some(i)
    } else {
        None
    }
}

// ---------------------------------------------------------------- клавиатура
pub const KEY_X0: i32 = 89;
pub const KEY_W: i32 = 288;
pub const KEY_Y0: i32 = 76;
pub const ROW_H: i32 = 28;
pub const KEY_ROWS: usize = 5;
pub const PAD_X0: i32 = 70;
pub const PAD_W: i32 = 326;
pub const PAD_Y0: i32 = 256;
pub const PAD_H: i32 = 140;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Layer {
    Letters,
    Digits,
    Words,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Act {
    Ins(&'static str),
    Back,
    Space,
    Send,
    Go(Layer),
}

#[derive(Clone, Copy)]
pub struct Key {
    pub label: &'static str,
    pub w: u8, // ширина в условных единицах, в каждом ряду сумма 18
    pub act: Act,
}

const fn ch(s: &'static str) -> Key {
    Key { label: s, w: 2, act: Act::Ins(s) }
}
const fn ins(label: &'static str, w: u8, text: &'static str) -> Key {
    Key { label, w, act: Act::Ins(text) }
}
const fn func(label: &'static str, w: u8, act: Act) -> Key {
    Key { label, w, act }
}

static L0: [Key; 9] = [ch("а"), ch("б"), ch("в"), ch("г"), ch("д"), ch("е"), ch("ё"), ch("ж"), ch("з")];
static L1: [Key; 9] = [ch("и"), ch("й"), ch("к"), ch("л"), ch("м"), ch("н"), ch("о"), ch("п"), ch("р")];
static L2: [Key; 9] = [ch("с"), ch("т"), ch("у"), ch("ф"), ch("х"), ch("ц"), ch("ч"), ch("ш"), ch("щ")];
static L3: [Key; 6] = [
    ins("ъ", 3, "ъ"),
    ins("ы", 3, "ы"),
    ins("ь", 3, "ь"),
    ins("э", 3, "э"),
    ins("ю", 3, "ю"),
    ins("я", 3, "я"),
];
static L4: [Key; 5] = [
    func("123", 4, Act::Go(Layer::Digits)),
    func("слов", 4, Act::Go(Layer::Words)),
    func("_", 4, Act::Space),
    func("<", 3, Act::Back),
    func("OK", 3, Act::Send),
];

static D0: [Key; 9] = [ch("1"), ch("2"), ch("3"), ch("4"), ch("5"), ch("6"), ch("7"), ch("8"), ch("9")];
static D1: [Key; 9] = [ch("0"), ch("+"), ch("-"), ch("*"), ch("/"), ch("="), ch("("), ch(")"), ch("^")];
static D2: [Key; 8] = [
    ch("."),
    ch(","),
    ch("?"),
    ch("!"),
    ch(":"),
    ch("%"),
    ins("кор", 3, "корень("),
    ins("x", 3, "x"),
];
static D3: [Key; 9] = [ch("y"), ch("z"), ch("a"), ch("b"), ch("c"), ch("n"), ch("m"), ch("k"), ch("t")];
static D4: [Key; 5] = [
    func("абв", 4, Act::Go(Layer::Letters)),
    func("слов", 4, Act::Go(Layer::Words)),
    func("_", 4, Act::Space),
    func("<", 3, Act::Back),
    func("OK", 3, Act::Send),
];

static W0: [Key; 2] = [ins("реши", 9, "реши "), ins("посчитай", 9, "посчитай ")];
static W1: [Key; 2] = [ins("поищи", 9, "поищи "), ins("объясни", 9, "объясни ")];
static W2: [Key; 2] = [ins("найди", 9, "найди "), ins("докажи", 9, "докажи ")];
static W3: [Key; 2] = [ins("упрости", 9, "упрости "), ins("вычисли", 9, "вычисли ")];
static W4: [Key; 5] = [
    func("абв", 4, Act::Go(Layer::Letters)),
    func("123", 4, Act::Go(Layer::Digits)),
    func("_", 4, Act::Space),
    func("<", 3, Act::Back),
    func("OK", 3, Act::Send),
];

pub fn rows(layer: Layer) -> [&'static [Key]; KEY_ROWS] {
    match layer {
        Layer::Letters => [&L0[..], &L1[..], &L2[..], &L3[..], &L4[..]],
        Layer::Digits => [&D0[..], &D1[..], &D2[..], &D3[..], &D4[..]],
        Layer::Words => [&W0[..], &W1[..], &W2[..], &W3[..], &W4[..]],
    }
}

pub fn total_w(row: &[Key]) -> i32 {
    row.iter().map(|k| k.w as i32).sum()
}

fn col_at(row: &[Key], u: i32) -> usize {
    let mut acc = 0;
    for (i, k) in row.iter().enumerate() {
        acc += k.w as i32;
        if u < acc {
            return i;
        }
    }
    row.len() - 1
}

/// Прямое касание клавиши на экране.
pub fn key_direct(layer: Layer, x: i32, y: i32) -> Option<(usize, usize)> {
    let (dx, dy) = (x - KEY_X0, y - KEY_Y0);
    if dx < 0 || dx >= KEY_W || dy < 0 || dy >= ROW_H * KEY_ROWS as i32 {
        return None;
    }
    let r = (dy / ROW_H) as usize;
    let row = rows(layer)[r];
    Some((r, col_at(row, dx * total_w(row) / KEY_W)))
}

/// Касание тач-пада: то же место клавиатуры, только в нижней зоне.
pub fn key_pad(layer: Layer, x: i32, y: i32) -> Option<(usize, usize)> {
    let (dx, dy) = (x - PAD_X0, y - PAD_Y0);
    if dx < 0 || dx >= PAD_W || dy < 0 || dy >= PAD_H {
        return None;
    }
    let r = (dy * KEY_ROWS as i32 / PAD_H) as usize;
    let row = rows(layer)[r];
    Some((r, col_at(row, dx * total_w(row) / PAD_W)))
}

/// Прямоугольник клавиши (x, y, ширина, высота) без зазоров.
pub fn key_rect(layer: Layer, r: usize, c: usize) -> (i32, i32, i32, i32) {
    let row = rows(layer)[r];
    let total = total_w(row);
    let before: i32 = row[..c].iter().map(|k| k.w as i32).sum();
    let x0 = KEY_X0 + before * KEY_W / total;
    let x1 = KEY_X0 + (before + row[c].w as i32) * KEY_W / total;
    (x0, KEY_Y0 + ROW_H * r as i32, x1 - x0, ROW_H)
}

// ---------------------------------------------------------------- вводимый текст
pub const INPUT_MAX: usize = 120;

pub struct Input {
    buf: [u8; INPUT_MAX],
    len: usize,
}

impl Input {
    pub const fn new() -> Self {
        Input { buf: [0; INPUT_MAX], len: 0 }
    }
    pub fn len(&self) -> usize {
        self.len
    }
    pub fn text(&self) -> &str {
        text_of(&self.buf[..self.len])
    }
    pub fn clear(&mut self) {
        self.len = 0;
    }
    /// false, если не влезает.
    pub fn push(&mut self, s: &str) -> bool {
        if self.len + s.len() > INPUT_MAX {
            return false;
        }
        self.buf[self.len..self.len + s.len()].copy_from_slice(s.as_bytes());
        self.len += s.len();
        true
    }
    /// Стирает один символ целиком (в кириллице это два байта).
    pub fn back(&mut self) {
        while self.len > 0 {
            self.len -= 1;
            if (self.buf[self.len] & 0xC0) != 0x80 {
                break;
            }
        }
    }
    pub fn space(&mut self) {
        if self.len > 0 && self.buf[self.len - 1] != b' ' {
            self.push(" ");
        }
    }
    /// Последние n символов: для строки ввода наверху.
    pub fn tail(&self, n: usize) -> &str {
        let s = self.text();
        let count = s.chars().count();
        if count <= n {
            return s;
        }
        match s.char_indices().nth(count - n) {
            Some((i, _)) => &s[i..],
            None => s,
        }
    }
}

/// "r2Q" + номер предмета + текст.
pub fn question_message<'a>(subject: u8, text: &str, out: &'a mut [u8; 128]) -> &'a [u8] {
    out[..3].copy_from_slice(b"r2Q");
    out[3] = subject;
    let n = text.len().min(INPUT_MAX);
    out[4..4 + n].copy_from_slice(&text.as_bytes()[..n]);
    &out[..4 + n]
}

// ---------------------------------------------------------------- ответ
pub const ANS_MAX: usize = 2400;

#[derive(Debug, PartialEq)]
pub enum Applied {
    Ignored,
    Partial,
    Done,
}

/// Ответ от телефона: "r2B" очистить, "r2D" + текст, "r2E" готово.
pub fn apply_answer(msg: &[u8], buf: &mut [u8; ANS_MAX], len: &mut usize) -> Applied {
    match msg {
        [b'r', b'2', b'B', ..] => {
            *len = 0;
            Applied::Partial
        }
        [b'r', b'2', b'D', data @ ..] => {
            let n = data.len().min(ANS_MAX - *len);
            buf[*len..*len + n].copy_from_slice(&data[..n]);
            *len += n;
            Applied::Partial
        }
        [b'r', b'2', b'E', ..] => Applied::Done,
        _ => Applied::Ignored,
    }
}

// ---------------------------------------------------------------- страницы ответа (как в Reader)
pub const MAX_PAGES: usize = 96;

pub const C: i32 = 233; // центр и радиус круглого экрана 466x466
pub const A_ROWS: usize = 16;
pub const A_Y0: i32 = 44;
pub const A_ROW_H: i32 = 22; // клетка 16 px + 6 px зазор
const MARGIN: i32 = 8;
const MAX_CHARS: usize = 28;
const MAX_BYTES: usize = 60; // text() режет всё, что длиннее 64 байт

pub fn isqrt(n: i32) -> i32 {
    if n <= 0 {
        return 0;
    }
    let mut x = 0;
    while (x + 1) * (x + 1) <= n {
        x += 1;
    }
    x
}

pub fn row_y(i: usize) -> i32 {
    A_Y0 + A_ROW_H * i as i32
}

/// Сколько символов (клетки 16 px) влезает в строку i с запасом от края круга.
pub fn row_chars(i: usize) -> usize {
    let top = row_y(i);
    let bot = top + 16;
    let d = (top - C).abs().max((bot - C).abs());
    let half = isqrt(C * C - d * d);
    let w = 2 * (half - MARGIN);
    if w < 16 {
        1
    } else {
        ((w / 16) as usize).min(MAX_CHARS)
    }
}

/// Левый край строки i: текст идёт вдоль дуги круга.
pub fn row_x(i: usize) -> i32 {
    C - 8 * row_chars(i) as i32
}

/// Одна строка не длиннее `max` символов, начиная с `pos`.
/// Возвращает (начало, конец, откуда читать дальше). Перенос по словам.
pub fn next_line(text: &str, pos: usize, max: usize) -> (usize, usize, usize) {
    let max = max.max(1);
    let b = text.as_bytes();
    let mut start = pos;
    while start < b.len() && b[start] == b' ' {
        start += 1;
    }
    let mut chars = 0usize;
    let mut bytes = 0usize;
    let mut last_space: Option<usize> = None;
    for (off, ch) in text[start..].char_indices() {
        let i = start + off;
        if ch == '\n' {
            return (start, i, i + 1);
        }
        if chars == max || bytes + ch.len_utf8() > MAX_BYTES {
            if ch == ' ' {
                return (start, i, i + 1);
            }
            return match last_space {
                Some(s) => (start, s, s + 1),
                None => (start, i, i),
            };
        }
        if ch == ' ' {
            last_space = Some(i);
        }
        chars += 1;
        bytes += ch.len_utf8();
    }
    (start, text.len(), text.len())
}

/// Заполняет `starts` началами страниц, возвращает число страниц (минимум 1).
pub fn paginate(text: &str, starts: &mut [usize; MAX_PAGES]) -> usize {
    let mut pos = 0usize;
    let mut pages = 0usize;
    while pos < text.len() && pages < MAX_PAGES {
        starts[pages] = pos;
        pages += 1;
        for r in 0..A_ROWS {
            if pos >= text.len() {
                break;
            }
            let (_, _, next) = next_line(text, pos, row_chars(r));
            pos = next;
        }
    }
    if pages == 0 {
        starts[0] = 0;
        pages = 1;
    }
    pages
}

/// Самый длинный корректный UTF-8 префикс (чанки могут резать символ пополам).
pub fn text_of(buf: &[u8]) -> &str {
    match core::str::from_utf8(buf) {
        Ok(s) => s,
        Err(e) => core::str::from_utf8(&buf[..e.valid_up_to()]).unwrap_or(""),
    }
}

/// "3/12" без кучи.
pub fn page_label(page: usize, pages: usize, buf: &mut [u8; 8]) -> &str {
    let mut at = 0usize;
    push_num(buf, &mut at, page + 1);
    buf[at] = b'/';
    at += 1;
    push_num(buf, &mut at, pages);
    core::str::from_utf8(&buf[..at]).unwrap_or("?")
}

fn push_num(buf: &mut [u8; 8], at: &mut usize, n: usize) {
    if n >= 100 {
        buf[*at] = b'0' + (n / 100 % 10) as u8;
        *at += 1;
    }
    if n >= 10 {
        buf[*at] = b'0' + (n / 10 % 10) as u8;
        *at += 1;
    }
    buf[*at] = b'0' + (n % 10) as u8;
    *at += 1;
}


#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_rows_sum_to_18_and_fit_the_round_screen() {
        for layer in [Layer::Letters, Layer::Digits, Layer::Words] {
            for (r, row) in rows(layer).iter().enumerate() {
                assert_eq!(total_w(row), 18, "{layer:?} row {r}");
                for c in 0..row.len() {
                    let (x, y, w, h) = key_rect(layer, r, c);
                    // все четыре угла клавиши внутри круга экрана
                    for (px, py) in [(x, y), (x + w, y), (x, y + h), (x + w, y + h)] {
                        let (dx, dy) = (px - 233, py - 233);
                        assert!(dx * dx + dy * dy <= 233 * 233, "{layer:?} key {r},{c} sticks out");
                    }
                    // подпись помещается в клавишу
                    let need = row[c].label.chars().count() as i32 * 16;
                    assert!(need <= w, "{layer:?} label {:?} needs {need}px, key is {w}px", row[c].label);
                }
            }
        }
    }

    #[test]
    fn pad_and_screen_corners_fit_the_circle() {
        for (x, y) in [(PAD_X0, PAD_Y0), (PAD_X0 + PAD_W, PAD_Y0), (PAD_X0, PAD_Y0 + PAD_H), (PAD_X0 + PAD_W, PAD_Y0 + PAD_H)] {
            let (dx, dy) = (x - 233, y - 233);
            assert!(dx * dx + dy * dy <= 233 * 233, "pad corner {x},{y}");
        }
        // меню
        let (x0, x1) = (MENU_X0, MENU_X0 + MENU_W);
        for i in [0, SUBJECTS.len() - 1] {
            let y0 = MENU_Y0 + MENU_H * i as i32;
            for (x, y) in [(x0, y0), (x1, y0), (x0, y0 + MENU_H), (x1, y0 + MENU_H)] {
                let (dx, dy) = (x - 233, y - 233);
                assert!(dx * dx + dy * dy <= 233 * 233, "menu corner {x},{y}");
            }
        }
        // самые длинные названия предметов помещаются в строку меню
        assert!(SUBJECTS.iter().all(|s| s.chars().count() as i32 * 16 <= MENU_W));
    }

    #[test]
    fn every_key_is_reachable_from_the_pad_and_from_the_screen() {
        for layer in [Layer::Letters, Layer::Digits, Layer::Words] {
            for (r, row) in rows(layer).iter().enumerate() {
                for c in 0..row.len() {
                    let (x, y, w, h) = key_rect(layer, r, c);
                    // касание в центре клавиши на экране попадает в неё
                    assert_eq!(key_direct(layer, x + w / 2, y + h / 2), Some((r, c)));
                    // касание в соответствующем месте тач-пада тоже
                    let px = PAD_X0 + ((x + w / 2) - KEY_X0) * PAD_W / KEY_W;
                    let py = PAD_Y0 + (r as i32 * PAD_H / KEY_ROWS as i32) + PAD_H / KEY_ROWS as i32 / 2;
                    assert_eq!(key_pad(layer, px, py), Some((r, c)), "{layer:?} pad {r},{c}");
                }
            }
        }
        assert_eq!(key_direct(Layer::Letters, 0, 0), None);
        assert_eq!(key_pad(Layer::Letters, 233, 100), None);
        assert_eq!(key_pad(Layer::Letters, PAD_X0 - 1, PAD_Y0 + 5), None);
    }

    #[test]
    fn menu_hit_maps_rows() {
        assert_eq!(menu_hit(10), None);
        assert_eq!(menu_hit(MENU_Y0), Some(0));
        assert_eq!(menu_hit(MENU_Y0 + MENU_H * 8 + 5), Some(8));
        assert_eq!(menu_hit(MENU_Y0 + MENU_H * 9), None);
    }

    #[test]
    fn input_editing_with_cyrillic() {
        let mut i = Input::new();
        assert!(i.push("реши "));
        assert!(i.push("2"));
        assert_eq!(i.text(), "реши 2");
        i.back();
        i.back();
        assert_eq!(i.text(), "реши");
        i.back();
        assert_eq!(i.text(), "реш");
        i.space();
        i.space(); // двойной пробел не ставится
        assert_eq!(i.text(), "реш ");
        i.clear();
        i.space(); // пробел в начале не ставится
        assert_eq!(i.len(), 0);
        i.back(); // стирание пустого не паникует
    }

    #[test]
    fn input_limit_and_tail() {
        let mut i = Input::new();
        for _ in 0..60 {
            assert!(i.push("ы"));
        }
        assert!(!i.push("ы"), "лимит 120 байт");
        assert_eq!(i.len(), INPUT_MAX);
        assert_eq!(i.tail(15).chars().count(), 15);
        let mut j = Input::new();
        j.push("abc");
        assert_eq!(j.tail(15), "abc");
    }

    #[test]
    fn question_message_layout() {
        let mut out = [0u8; 128];
        let m = question_message(3, "реши x", &mut out);
        assert_eq!(&m[..4], b"r2Q\x03");
        assert_eq!(&m[4..], "реши x".as_bytes());
        let mut i = Input::new();
        while i.push("я") {}
        let mut out2 = [0u8; 128];
        assert!(question_message(0, i.text(), &mut out2).len() <= 128);
    }

    #[test]
    fn answer_flow_and_overflow() {
        let mut buf = [0u8; ANS_MAX];
        let mut len = 7;
        assert_eq!(apply_answer(b"r2B", &mut buf, &mut len), Applied::Partial);
        assert_eq!(len, 0);
        assert_eq!(apply_answer(b"r2Dhel", &mut buf, &mut len), Applied::Partial);
        assert_eq!(apply_answer(b"r2Dlo", &mut buf, &mut len), Applied::Partial);
        assert_eq!(&buf[..len], b"hello");
        assert_eq!(apply_answer(b"r2E", &mut buf, &mut len), Applied::Done);
        assert_eq!(apply_answer(b"r1D", &mut buf, &mut len), Applied::Ignored);
        let big = [b'x'; 125];
        for _ in 0..30 {
            apply_answer(&[b"r2D".as_slice(), &big].concat(), &mut buf, &mut len);
        }
        assert_eq!(len, ANS_MAX);
    }

    #[test]
    fn answer_pages_fit_in_the_cap() {
        let t = "слово ".repeat(400);
        let mut starts = [0usize; MAX_PAGES];
        let pages = paginate(&t[..t.len().min(ANS_MAX)], &mut starts);
        assert!(pages >= 2 && pages < MAX_PAGES);
    }
}
