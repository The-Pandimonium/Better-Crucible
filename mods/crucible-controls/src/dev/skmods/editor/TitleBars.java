package dev.skmods.editor;

import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Window;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

/**
 * The title bar of the editor's windows in dark mode. The title bar belongs to the system, not to Java: on Windows the window is asked for its dark title bar
 * (the same switch the system's own programs use, DwmSetWindowAttribute), on macOS the window is given the dark appearance; elsewhere nothing is done.
 * Nothing of the game is touched: it is a request to the operating system for the mod's own windows, and switching dark mode off asks for the light one back.
 */
final class TitleBars {
    private TitleBars() {
    }

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");
    private static boolean tried, ready, reported;
    private static MethodHandle findEx, threadProcess, setAttribute, setPos;

    static void set(Window w, boolean dark) {
        try {
            if (MAC) {
                if (w instanceof javax.swing.RootPaneContainer) {
                    ((javax.swing.RootPaneContainer) w).getRootPane().putClientProperty("apple.awt.windowAppearance", dark ? "NSAppearanceNameDarkAqua" : "NSAppearanceNameAqua");
                }
            } else if (WINDOWS) {
                windows(w, dark);
            }
        } catch (Throwable t) {
            if (!reported) {
                reported = true;
                System.err.println("[editor] could not change the title bar for Dark Mode: " + t);
            }
        }
    }

    private static void init() {
        if (tried) return;
        tried = true;
        Linker linker = Linker.nativeLinker();
        Arena global = Arena.global();
        SymbolLookup user32 = SymbolLookup.libraryLookup("user32", global);
        SymbolLookup dwm = SymbolLookup.libraryLookup("dwmapi", global);
        ValueLayout.OfInt I = ValueLayout.JAVA_INT;
        findEx = linker.downcallHandle(user32.find("FindWindowExW").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        threadProcess = linker.downcallHandle(user32.find("GetWindowThreadProcessId").orElseThrow(), FunctionDescriptor.of(I, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        setPos = linker.downcallHandle(user32.find("SetWindowPos").orElseThrow(),
            FunctionDescriptor.of(I, ValueLayout.ADDRESS, ValueLayout.ADDRESS, I, I, I, I, I));
        setAttribute = linker.downcallHandle(dwm.find("DwmSetWindowAttribute").orElseThrow(), FunctionDescriptor.of(I, ValueLayout.ADDRESS, I, ValueLayout.ADDRESS, I));
        ready = true;
    }

    private static void windows(Window w, boolean dark) throws Throwable {
        String title;
        boolean decorated;
        String cls;
        if (w instanceof Frame) {
            title = ((Frame) w).getTitle();
            decorated = !((Frame) w).isUndecorated();
            cls = "SunAwtFrame";
        } else if (w instanceof Dialog) {
            title = ((Dialog) w).getTitle();
            decorated = !((Dialog) w).isUndecorated();
            cls = "SunAwtDialog";
        } else {
            return;
        }
        if (!decorated || title == null || title.isEmpty() || !w.isShowing()) return;
        init();
        if (!ready) return;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment className = a.allocateFrom(cls, StandardCharsets.UTF_16LE);
            MemorySegment windowTitle = a.allocateFrom(title, StandardCharsets.UTF_16LE);
            MemorySegment value = a.allocate(ValueLayout.JAVA_INT);
            value.set(ValueLayout.JAVA_INT, 0, dark ? 1 : 0);
            MemorySegment pid = a.allocate(ValueLayout.JAVA_INT);
            long mine = ProcessHandle.current().pid();
            MemorySegment prev = MemorySegment.NULL;
            for (int i = 0; i < 8; i++) {
                MemorySegment h = (MemorySegment) findEx.invoke(MemorySegment.NULL, prev, className, windowTitle);
                if (h.address() == 0) break;
                prev = h;
                int ignored = (int) threadProcess.invoke(h, pid);
                if ((pid.get(ValueLayout.JAVA_INT, 0) & 0xffffffffL) != mine) continue;
                int r = (int) setAttribute.invoke(h, 20, value, 4); // DWMWA_USE_IMMERSIVE_DARK_MODE (the same switch had number 19 before Windows 10 20H1)
                if (r != 0) setAttribute.invoke(h, 19, value, 4);
                // draw the title bar again now: SWP_NOSIZE | SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED
                int ignored2 = (int) setPos.invoke(h, MemorySegment.NULL, 0, 0, 0, 0, 0x37);
            }
        }
    }
}
