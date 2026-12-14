//! kyo-gpui patch: window decorations through libdecor on compositors without server-side
//! decorations (GNOME's mutter does not implement `xdg-decoration`).
//!
//! libdecor (`libdecor-0.so.0`) is loaded at runtime, so a system without it keeps upstream GPUI's
//! behavior (client-side decorations the app draws). Its GTK plugin draws the same header bar GTK
//! apps get. libdecor shares GPUI's `wl_display`: the plugin reads the same socket, so GPUI's
//! Wayland source calls [`Context::dispatch`] after dispatching its own queue.
//!
//! A decorated window has no `xdg_toplevel` proxy of its own on the GPUI side. libdecor owns the
//! `xdg_surface` and `xdg_toplevel`, reports configures through [`Frame`]'s callbacks, and acks them
//! in `libdecor_frame_commit`. Set `KYO_GPUI_LIBDECOR=0` to turn it off.

use std::cell::RefCell;
use std::ffi::{CString, c_char, c_int, c_void};
use std::ptr::{self, NonNull};
use std::rc::Rc;

use wayland_client::{Proxy, protocol::wl_surface};
use wayland_protocols::xdg::shell::client::xdg_toplevel;

use super::window::{ConfigureAck, WaylandWindowStatePtr};

type Ptr = *mut c_void;

#[repr(C)]
struct ContextInterface {
    error: extern "C" fn(Ptr, c_int, *const c_char),
    reserved: [Option<extern "C" fn()>; 10],
}

#[repr(C)]
struct FrameInterface {
    configure: extern "C" fn(Ptr, Ptr, Ptr),
    close: extern "C" fn(Ptr, Ptr),
    commit: extern "C" fn(Ptr, Ptr),
    dismiss_popup: extern "C" fn(Ptr, *const c_char, Ptr),
    reserved: [Option<extern "C" fn()>; 10],
}

static CONTEXT_INTERFACE: ContextInterface = ContextInterface {
    error: on_error,
    reserved: [None; 10],
};

static FRAME_INTERFACE: FrameInterface = FrameInterface {
    configure: on_configure,
    close: on_close,
    commit: on_commit,
    dismiss_popup: on_dismiss_popup,
    reserved: [None; 10],
};

// libdecor_window_state bits
const STATE_MAXIMIZED: u32 = 1 << 1;
const STATE_FULLSCREEN: u32 = 1 << 2;
const STATE_TILED_LEFT: u32 = 1 << 3;
const STATE_TILED_RIGHT: u32 = 1 << 4;
const STATE_TILED_TOP: u32 = 1 << 5;
const STATE_TILED_BOTTOM: u32 = 1 << 6;
const STATE_SUSPENDED: u32 = 1 << 7;

// libdecor_capabilities bits
const ACTION_RESIZE: u32 = 1 << 1;

/// The libdecor entry points kyo-gpui uses, resolved from `libdecor-0.so.0`.
struct Api {
    _lib: libloading::Library,
    new: unsafe extern "C" fn(Ptr, *const ContextInterface) -> Ptr,
    unref: unsafe extern "C" fn(Ptr),
    dispatch: unsafe extern "C" fn(Ptr, c_int) -> c_int,
    decorate: unsafe extern "C" fn(Ptr, Ptr, *const FrameInterface, Ptr) -> Ptr,
    frame_unref: unsafe extern "C" fn(Ptr),
    frame_set_title: unsafe extern "C" fn(Ptr, *const c_char),
    frame_set_app_id: unsafe extern "C" fn(Ptr, *const c_char),
    frame_set_min_content_size: unsafe extern "C" fn(Ptr, c_int, c_int),
    frame_set_max_content_size: unsafe extern "C" fn(Ptr, c_int, c_int),
    frame_unset_capabilities: unsafe extern "C" fn(Ptr, u32),
    frame_map: unsafe extern "C" fn(Ptr),
    frame_commit: unsafe extern "C" fn(Ptr, Ptr, Ptr),
    frame_set_minimized: unsafe extern "C" fn(Ptr),
    frame_set_maximized: unsafe extern "C" fn(Ptr),
    frame_unset_maximized: unsafe extern "C" fn(Ptr),
    frame_set_fullscreen: unsafe extern "C" fn(Ptr, Ptr),
    frame_unset_fullscreen: unsafe extern "C" fn(Ptr),
    frame_move: unsafe extern "C" fn(Ptr, Ptr, u32),
    frame_resize: unsafe extern "C" fn(Ptr, Ptr, u32, c_int),
    frame_show_window_menu: unsafe extern "C" fn(Ptr, Ptr, u32, c_int, c_int),
    state_new: unsafe extern "C" fn(c_int, c_int) -> Ptr,
    state_free: unsafe extern "C" fn(Ptr),
    configuration_get_content_size: unsafe extern "C" fn(Ptr, Ptr, *mut c_int, *mut c_int) -> bool,
    configuration_get_window_state: unsafe extern "C" fn(Ptr, *mut u32) -> bool,
}

impl Api {
    fn load() -> Result<Self, libloading::Error> {
        // SAFETY: loading libdecor runs no initializers with preconditions, and every symbol is
        // read with the signature libdecor.h declares for it.
        unsafe {
            let lib = libloading::Library::new("libdecor-0.so.0")?;
            macro_rules! sym {
                ($name:literal) => {
                    *lib.get(concat!($name, "\0").as_bytes())?
                };
            }
            Ok(Api {
                new: sym!("libdecor_new"),
                unref: sym!("libdecor_unref"),
                dispatch: sym!("libdecor_dispatch"),
                decorate: sym!("libdecor_decorate"),
                frame_unref: sym!("libdecor_frame_unref"),
                frame_set_title: sym!("libdecor_frame_set_title"),
                frame_set_app_id: sym!("libdecor_frame_set_app_id"),
                frame_set_min_content_size: sym!("libdecor_frame_set_min_content_size"),
                frame_set_max_content_size: sym!("libdecor_frame_set_max_content_size"),
                frame_unset_capabilities: sym!("libdecor_frame_unset_capabilities"),
                frame_map: sym!("libdecor_frame_map"),
                frame_commit: sym!("libdecor_frame_commit"),
                frame_set_minimized: sym!("libdecor_frame_set_minimized"),
                frame_set_maximized: sym!("libdecor_frame_set_maximized"),
                frame_unset_maximized: sym!("libdecor_frame_unset_maximized"),
                frame_set_fullscreen: sym!("libdecor_frame_set_fullscreen"),
                frame_unset_fullscreen: sym!("libdecor_frame_unset_fullscreen"),
                frame_move: sym!("libdecor_frame_move"),
                frame_resize: sym!("libdecor_frame_resize"),
                frame_show_window_menu: sym!("libdecor_frame_show_window_menu"),
                state_new: sym!("libdecor_state_new"),
                state_free: sym!("libdecor_state_free"),
                configuration_get_content_size: sym!("libdecor_configuration_get_content_size"),
                configuration_get_window_state: sym!("libdecor_configuration_get_window_state"),
                _lib: lib,
            })
        }
    }
}

/// A libdecor context on GPUI's `wl_display`.
pub struct Context {
    api: Api,
    ptr: NonNull<c_void>,
}

impl Context {
    /// Loads libdecor and creates a context on `display`, or returns `None` (with the reason
    /// logged) when it is turned off, missing, or fails to start.
    pub fn new(display: Ptr) -> Option<Rc<Self>> {
        if std::env::var_os("KYO_GPUI_LIBDECOR").is_some_and(|v| v == "0") {
            return None;
        }
        let api = match Api::load() {
            Ok(api) => api,
            Err(error) => {
                // GPUI installs no logger, so say it on stderr: this compositor won't decorate the
                // window, and without libdecor it has no title bar.
                eprintln!(
                    "kyo-gpui: windows have no title bar: this compositor doesn't draw decorations and \
                     libdecor could not be loaded ({error}). Install libdecor, or set \
                     KYO_GPUI_LIBDECOR=0 to silence this."
                );
                return None;
            }
        };
        // SAFETY: `display` is GPUI's live `wl_display`, and the interface is 'static.
        let ptr = unsafe { (api.new)(display, &CONTEXT_INTERFACE) };
        let Some(ptr) = NonNull::new(ptr) else {
            eprintln!("kyo-gpui: windows have no title bar: libdecor failed to start.");
            return None;
        };
        Some(Rc::new(Context { api, ptr }))
    }

    /// Runs pending libdecor work without blocking. Call it after GPUI dispatches its own queue.
    pub fn dispatch(&self) {
        // SAFETY: the context is live, and a zero timeout never blocks.
        unsafe { (self.api.dispatch)(self.ptr.as_ptr(), 0) };
    }

    /// Decorates `surface` as a toplevel with `title` and `app_id`, and maps it.
    pub fn decorate(
        self: &Rc<Self>,
        surface: &wl_surface::WlSurface,
        title: Option<&str>,
        app_id: Option<&str>,
        min_size: Option<(i32, i32)>,
        resizable: bool,
    ) -> Option<Frame> {
        let data = Box::new(FrameData { window: RefCell::new(None), surface: surface.clone(), context: self.clone() });
        let surface_ptr = surface.id().as_ptr().cast::<c_void>();
        let user_data = ptr::from_ref::<FrameData>(&data).cast_mut().cast::<c_void>();
        // SAFETY: the surface is live and has no role yet; `data` outlives the frame (it is
        // dropped after `libdecor_frame_unref` in `Frame::drop`).
        let ptr = unsafe { (self.api.decorate)(self.ptr.as_ptr(), surface_ptr, &FRAME_INTERFACE, user_data) };
        let frame = Frame { context: self.clone(), ptr: NonNull::new(ptr)?, data };
        if let Some(title) = title {
            frame.set_title(title);
        }
        if let Some(app_id) = app_id {
            frame.set_app_id(app_id);
        }
        if let Some((w, h)) = min_size {
            // SAFETY: the frame is live.
            unsafe { (self.api.frame_set_min_content_size)(frame.raw(), w, h) };
        }
        if !resizable {
            // SAFETY: the frame is live.
            unsafe { (self.api.frame_unset_capabilities)(frame.raw(), ACTION_RESIZE) };
        }
        // SAFETY: the frame is live.
        unsafe { (self.api.frame_map)(frame.raw()) };
        Some(frame)
    }
}

impl Drop for Context {
    fn drop(&mut self) {
        // SAFETY: the context is live and every frame holds an Rc to it, so none outlives it.
        unsafe { (self.api.unref)(self.ptr.as_ptr()) };
    }
}

/// What the frame callbacks need: the window to deliver events to, set once it exists.
struct FrameData {
    window: RefCell<Option<WaylandWindowStatePtr>>,
    surface: wl_surface::WlSurface,
    context: Rc<Context>,
}

/// One decorated toplevel. Dropping it destroys libdecor's `xdg_toplevel` and `xdg_surface`.
pub struct Frame {
    context: Rc<Context>,
    ptr: NonNull<c_void>,
    data: Box<FrameData>,
}

impl Frame {
    fn raw(&self) -> Ptr {
        self.ptr.as_ptr()
    }

    fn api(&self) -> &Api {
        &self.context.api
    }

    /// Routes this frame's configure and close events to `window`.
    pub fn attach(&self, window: WaylandWindowStatePtr) {
        *self.data.window.borrow_mut() = Some(window);
    }

    /// Stops routing events, breaking the window -> frame -> window cycle before teardown.
    pub fn detach(&self) {
        self.data.window.borrow_mut().take();
    }

    pub fn set_title(&self, title: &str) {
        let title = CString::new(title.replace('\0', "")).unwrap_or_default();
        // SAFETY: the frame is live; libdecor copies the string.
        unsafe { (self.api().frame_set_title)(self.raw(), title.as_ptr()) };
    }

    pub fn set_app_id(&self, app_id: &str) {
        let app_id = CString::new(app_id.replace('\0', "")).unwrap_or_default();
        // SAFETY: the frame is live; libdecor copies the string.
        unsafe { (self.api().frame_set_app_id)(self.raw(), app_id.as_ptr()) };
    }

    pub fn set_max_content_size(&self, width: i32, height: i32) {
        // SAFETY: the frame is live.
        unsafe { (self.api().frame_set_max_content_size)(self.raw(), width, height) };
    }

    pub fn set_minimized(&self) {
        // SAFETY: the frame is live.
        unsafe { (self.api().frame_set_minimized)(self.raw()) };
    }

    pub fn set_maximized(&self, maximized: bool) {
        // SAFETY: the frame is live.
        unsafe {
            if maximized {
                (self.api().frame_set_maximized)(self.raw())
            } else {
                (self.api().frame_unset_maximized)(self.raw())
            }
        }
    }

    pub fn set_fullscreen(&self, fullscreen: bool) {
        // SAFETY: the frame is live; a null output lets the compositor choose.
        unsafe {
            if fullscreen {
                (self.api().frame_set_fullscreen)(self.raw(), ptr::null_mut())
            } else {
                (self.api().frame_unset_fullscreen)(self.raw())
            }
        }
    }

    pub fn start_move(&self, seat: &impl Proxy, serial: u32) {
        // SAFETY: the frame and seat are live.
        unsafe { (self.api().frame_move)(self.raw(), seat.id().as_ptr().cast(), serial) };
    }

    /// `edge` is an `xdg_toplevel` resize edge; libdecor's edge enum is ordered differently.
    pub fn start_resize(&self, seat: &impl Proxy, serial: u32, edge: xdg_toplevel::ResizeEdge) {
        use xdg_toplevel::ResizeEdge as E;
        let edge = match edge {
            E::Top => 1,
            E::Bottom => 2,
            E::Left => 3,
            E::TopLeft => 4,
            E::BottomLeft => 5,
            E::Right => 6,
            E::TopRight => 7,
            E::BottomRight => 8,
            _ => 0,
        };
        // SAFETY: the frame and seat are live.
        unsafe { (self.api().frame_resize)(self.raw(), seat.id().as_ptr().cast(), serial, edge) };
    }

    pub fn show_window_menu(&self, seat: &impl Proxy, serial: u32, x: i32, y: i32) {
        // SAFETY: the frame and seat are live.
        unsafe { (self.api().frame_show_window_menu)(self.raw(), seat.id().as_ptr().cast(), serial, x, y) };
    }

    /// Commits a `width` x `height` content size, acking `configuration` when it is non-null.
    fn commit(&self, width: i32, height: i32, configuration: Ptr) {
        // SAFETY: the frame is live, `configuration` is null or the one libdecor passed to the
        // configure callback that is still running, and the state is freed after use.
        unsafe {
            let state = (self.api().state_new)(width.max(1), height.max(1));
            (self.api().frame_commit)(self.raw(), state, configuration);
            (self.api().state_free)(state);
        }
    }
}

impl Drop for Frame {
    fn drop(&mut self) {
        self.detach();
        // SAFETY: the frame is live; after this libdecor calls none of its callbacks, so `data`
        // can be dropped next.
        unsafe { (self.api().frame_unref)(self.raw()) };
    }
}

/// How [`WaylandWindowStatePtr::apply_configure`] acks a configure on a libdecor window.
pub struct PendingCommit {
    configuration: Ptr,
}

impl PendingCommit {
    /// Acks the configure by committing the window's settled content size.
    pub fn commit(&self, frame: &Frame, width: i32, height: i32) {
        frame.commit(width, height, self.configuration);
    }
}

/// The `FrameData` a frame was created with.
///
/// # Safety
/// `user_data` must be the pointer libdecor passes to a frame callback; the data lives until after
/// `libdecor_frame_unref`, which stops the callbacks.
unsafe fn frame_data<'a>(user_data: Ptr) -> &'a FrameData {
    unsafe { &*user_data.cast::<FrameData>() }
}

fn window_of(user_data: Ptr) -> Option<WaylandWindowStatePtr> {
    // SAFETY: called only from frame callbacks.
    unsafe { frame_data(user_data) }.window.borrow().clone()
}

/// The `xdg_toplevel` configure states, as the wire array GPUI's handler parses.
fn xdg_states(window_state: u32) -> Vec<u8> {
    use xdg_toplevel::State as S;
    [
        (STATE_MAXIMIZED, S::Maximized),
        (STATE_FULLSCREEN, S::Fullscreen),
        (STATE_TILED_LEFT, S::TiledLeft),
        (STATE_TILED_RIGHT, S::TiledRight),
        (STATE_TILED_TOP, S::TiledTop),
        (STATE_TILED_BOTTOM, S::TiledBottom),
        (STATE_SUSPENDED, S::Suspended),
    ]
    .into_iter()
    .filter(|(bit, _)| window_state & bit != 0)
    .flat_map(|(_, state)| (state as u32).to_ne_bytes())
    .collect()
}

extern "C" fn on_error(_: Ptr, error: c_int, message: *const c_char) {
    let message = if message.is_null() {
        String::new()
    } else {
        // SAFETY: libdecor passes a NUL-terminated message.
        unsafe { std::ffi::CStr::from_ptr(message) }.to_string_lossy().into_owned()
    };
    log::error!("libdecor error {error}: {message}");
}

extern "C" fn on_configure(frame: Ptr, configuration: Ptr, user_data: Ptr) {
    let Some(window) = window_of(user_data) else { return };
    // SAFETY: a frame callback.
    let api = &unsafe { frame_data(user_data) }.context.api;
    let (mut width, mut height) = (0, 0);
    let mut window_state = 0u32;
    // SAFETY: libdecor passes a live frame and configuration for the duration of this callback.
    unsafe {
        if !(api.configuration_get_content_size)(configuration, frame, &mut width, &mut height) {
            (width, height) = (0, 0);
        }
        if !(api.configuration_get_window_state)(configuration, &mut window_state) {
            window_state = 0;
        }
    }
    window.handle_toplevel_event(xdg_toplevel::Event::Configure {
        width,
        height,
        states: xdg_states(window_state),
    });
    window.apply_configure(ConfigureAck::Libdecor(PendingCommit { configuration }));
}

extern "C" fn on_close(_: Ptr, user_data: Ptr) {
    let Some(window) = window_of(user_data) else { return };
    if window.handle_toplevel_event(xdg_toplevel::Event::Close) {
        window.close();
    }
}

extern "C" fn on_commit(_: Ptr, user_data: Ptr) {
    // SAFETY: a frame callback.
    unsafe { frame_data(user_data) }.surface.commit();
}

extern "C" fn on_dismiss_popup(_: Ptr, _: *const c_char, _: Ptr) {}
