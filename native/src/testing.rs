//! Headless test harness, built only with the `test-support` feature.
//!
//! GPUI's `TestApp` runs on a fake platform: no display, no GPU, a deterministic executor and a
//! stub text system, with simulated input. It is not `Send`, so it lives on one thread for the
//! whole process: the caller starts that thread and runs [`kg_test_loop`] on it, and every other
//! `kg_test_*` call sends that thread a command and waits for it to finish. Event callbacks fire on
//! the loop thread, exactly as they fire on the main thread in `kg_run`.

use std::ffi::CString;
use std::fmt::Write;
use std::sync::mpsc::{Receiver, Sender, channel};

use gpui::{MouseButton, TestApp, TestAppWindow, point};
#[cfg(feature = "kit")]
use gpui::AppContext;

use super::*;

enum Cmd {
    Open(f32, f32),
    Draw,
    Click(f32, f32),
    Hover(f32, f32),
    Scroll(f32, f32, f32, f32),
    Drag(f32, f32, f32, f32),
    Type(String),
    Keys(String),
    Stop,
}

type Envelope = (Cmd, Sender<()>);

static COMMANDS: LazyLock<(Mutex<Sender<Envelope>>, Mutex<Option<Receiver<Envelope>>>)> =
    LazyLock::new(|| {
        let (tx, rx) = channel();
        (Mutex::new(tx), Mutex::new(Some(rx)))
    });

/// Sends `cmd` to the loop thread and waits until it has run. Returns at once if the loop is gone.
fn call(cmd: Cmd) {
    let (done, wait) = channel();
    let sent = COMMANDS.0.lock().unwrap_or_else(|e| e.into_inner()).send((cmd, done));
    if sent.is_ok() {
        let _ = wait.recv();
    }
}

/// The window's root view: [`RootView`], inside gpui-component's `Root` for kit builds.
#[cfg(not(feature = "kit"))]
type WindowRoot = RootView;
#[cfg(feature = "kit")]
type WindowRoot = gpui_component::Root;

struct Harness {
    app: TestApp,
    window: Option<TestAppWindow<WindowRoot>>,
}

impl Harness {
    fn draw(&mut self) {
        self.app.run_until_parked();
        // Only what the next painted frame draws keeps bounds, so a node no longer shown (a hidden tab panel) reads as unlaid-out;
        // when nothing changed and GPUI skips the frame, the last frame's bounds stay.
        PAINTED.store(false, Ordering::Relaxed);
        if let Some(w) = self.window.as_mut() {
            w.draw();
        }
        self.app.run_until_parked();
    }

    fn open(&mut self, width: f32, height: f32) {
        if let Some(mut old) = self.window.take() {
            old.update(|_, window, _| window.remove_window());
        }
        let bounds = Bounds { origin: point(px(0.), px(0.)), size: size(px(width), px(height)) };
        let options = WindowOptions { window_bounds: Some(WindowBounds::Windowed(bounds)), ..Default::default() };
        #[cfg(not(feature = "kit"))]
        let window = self.app.open_window_with_options(options, |_, _| RootView);
        #[cfg(feature = "kit")]
        let window = self.app.open_window_with_options(options, |window, cx| {
            let view = cx.new(|_| RootView);
            gpui_component::Root::new(view, window, cx)
        });
        self.window = Some(window);
        self.draw();
    }

    fn pointer(&mut self, x: f32, y: f32, click: bool) {
        // Hit-testing reads the last frame, so draw the current tree first.
        self.draw();
        if let Some(w) = self.window.as_mut() {
            let at = point(px(x), px(y));
            w.simulate_mouse_move(at);
            if click {
                w.simulate_click(at, MouseButton::Left);
            }
        }
        self.app.run_until_parked();
    }

    /// Scrolls the element under (`x`, `y`) by (`dx`, `dy`) pixels, like a trackpad.
    fn scroll(&mut self, x: f32, y: f32, dx: f32, dy: f32) {
        self.draw();
        if let Some(w) = self.window.as_mut() {
            let at = point(px(x), px(y));
            w.simulate_mouse_move(at);
            w.simulate_scroll(at, point(px(dx), px(dy)));
        }
        self.draw();
    }

    /// Presses the left button at (`x0`, `y0`), moves to (`x1`, `y1`) in steps with it held, and releases it there.
    fn drag(&mut self, x0: f32, y0: f32, x1: f32, y1: f32) {
        self.draw();
        if let Some(w) = self.window.as_mut() {
            let from = point(px(x0), px(y0));
            w.simulate_mouse_move(from);
            w.simulate_mouse_down(from, MouseButton::Left);
        }
        const STEPS: u32 = 8;
        for step in 1..=STEPS {
            let t = step as f32 / STEPS as f32;
            let at = point(px(x0 + (x1 - x0) * t), px(y0 + (y1 - y0) * t));
            if let Some(w) = self.window.as_mut() {
                w.simulate_event(gpui::MouseMoveEvent { position: at, modifiers: Default::default(), pressed_button: Some(MouseButton::Left) });
            }
            self.draw();
        }
        if let Some(w) = self.window.as_mut() {
            w.simulate_mouse_up(point(px(x1), px(y1)), MouseButton::Left);
        }
        self.draw();
    }

    /// Presses `keystrokes` (space-separated, such as `down enter`) on the focused element.
    fn keys(&mut self, keystrokes: &str) {
        self.draw();
        if let Some(w) = self.window.as_mut() {
            w.simulate_keystrokes(keystrokes);
        }
        self.draw();
    }

    /// Types `text` into the focused element, one keystroke a character.
    fn type_text(&mut self, text: &str) {
        self.draw();
        if let Some(w) = self.window.as_mut() {
            w.simulate_input(text);
        }
        self.draw();
    }
}

/// Runs the harness on the calling thread until [`kg_test_stop`]. Call it once per process, from a
/// thread that may call back into the host language.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_loop() {
    let Some(rx) = COMMANDS.1.lock().unwrap_or_else(|e| e.into_inner()).take() else {
        eprintln!("kyo-gpui: kg_test_loop called twice");
        return;
    };
    RECORD_BOUNDS.store(true, Ordering::Relaxed);
    let mut h = Harness { app: TestApp::new(), window: None };
    #[cfg(feature = "kit")]
    h.app.update(gpui_component::init);
    while let Ok((cmd, done)) = rx.recv() {
        let stop = matches!(cmd, Cmd::Stop);
        match cmd {
            Cmd::Open(w, hgt) => h.open(w, hgt),
            Cmd::Draw => h.draw(),
            Cmd::Click(x, y) => h.pointer(x, y, true),
            Cmd::Hover(x, y) => h.pointer(x, y, false),
            Cmd::Scroll(x, y, dx, dy) => h.scroll(x, y, dx, dy),
            Cmd::Drag(x0, y0, x1, y1) => h.drag(x0, y0, x1, y1),
            Cmd::Type(text) => h.type_text(&text),
            Cmd::Keys(keys) => h.keys(&keys),
            Cmd::Stop => {}
        }
        let _ = done.send(());
        if stop {
            break;
        }
    }
}

/// Opens a `width` x `height` window showing the root node, replacing any previous one.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_open(width: f32, height: f32) {
    call(Cmd::Open(width, height));
}

/// Moves the pointer to (`x`, `y`) in window coordinates and clicks the left button.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_click(x: f32, y: f32) {
    call(Cmd::Click(x, y));
}

/// Moves the pointer to (`x`, `y`) in window coordinates.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_hover(x: f32, y: f32) {
    call(Cmd::Hover(x, y));
}

/// Scrolls the element under (`x`, `y`) by (`dx`, `dy`) pixels; a negative `dy` moves the content up, showing what is below.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_scroll(x: f32, y: f32, dx: f32, dy: f32) {
    call(Cmd::Scroll(x, y, dx, dy));
}

/// Drags with the left button from (`x0`, `y0`) to (`x1`, `y1`).
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_drag(x0: f32, y0: f32, x1: f32, y1: f32) {
    call(Cmd::Drag(x0, y0, x1, y1));
}

/// Types `text` into the focused element.
///
/// # Safety
/// `text` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_test_type(text: *const c_char) {
    call(Cmd::Type(unsafe { read_str(text) }));
}

/// Presses `keys`, space-separated keystrokes such as `down enter`, on the focused element.
///
/// # Safety
/// `keys` must be null or a valid NUL-terminated string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_test_keys(keys: *const c_char) {
    call(Cmd::Keys(unsafe { read_str(keys) }));
}

#[unsafe(no_mangle)]
pub extern "C" fn kg_test_stop() {
    call(Cmd::Stop);
}

/// Frees every node and recorded bound. Node ids keep increasing, so a stale id from an earlier
/// test never aliases a new node.
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_reset() {
    let mut t = tree();
    t.nodes.clear();
    t.root = None;
    drop(t);
    BOUNDS.lock().unwrap_or_else(|e| e.into_inner()).clear();
}

fn escape(s: &str) -> String {
    s.replace('\\', "\\\\").replace('\t', "\\t").replace('\n', "\\n")
}

fn write_node(out: &mut String, t: &Tree, bounds: &HashMap<u64, [f32; 4]>, id: u64, depth: usize) {
    let Some(n) = t.nodes.get(&id) else { return };
    let b = bounds
        .get(&id)
        .map(|[x, y, w, h]| format!("{x}\t{y}\t{w}\t{h}"))
        .unwrap_or_else(|| "-\t-\t-\t-".into());
    // A widget node's kind reads `2.<widget code>`.
    let kind = if n.kind == KIND_WIDGET { format!("{}.{}", n.kind, n.widget) } else { n.kind.to_string() };
    // A widget's props, sorted, as `name=value` joined by U+0001.
    let mut props: Vec<String> = n.props.iter().map(|(k, v)| format!("{k}={v}")).collect();
    props.sort();
    let props = escape(&props.join("\u{1}"));
    let _ = writeln!(out, "{depth}\t{id}\t{kind}\t{}\t{b}\t{}\t{}\t{props}", n.listeners, escape(&n.text), escape(&n.value));
    for c in &n.children {
        write_node(out, t, bounds, *c, depth + 1);
    }
}

/// Draws a frame, then returns the tree under the root, one node a line in depth-first order:
/// `depth \t id \t kind \t listeners \t x \t y \t width \t height \t text \t value \t props` (a widget's kind is
/// `2.<widget>`), with `-` for bounds the
/// last frame didn't lay out and `\\`, `\t`, `\n` escaped in the text. Free it with
/// [`kg_string_free`].
#[unsafe(no_mangle)]
pub extern "C" fn kg_test_snapshot() -> *mut c_char {
    call(Cmd::Draw);
    let t = tree();
    let bounds = BOUNDS.lock().unwrap_or_else(|e| e.into_inner());
    let mut out = String::new();
    if let Some(r) = t.root {
        write_node(&mut out, &t, &bounds, r, 0);
    }
    CString::new(out).unwrap_or_default().into_raw()
}

/// # Safety
/// `s` must come from [`kg_test_snapshot`] and not have been freed.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn kg_string_free(s: *mut c_char) {
    if !s.is_null() {
        drop(unsafe { CString::from_raw(s) });
    }
}
