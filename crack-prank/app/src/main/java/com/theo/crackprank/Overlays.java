package com.theo.crackprank;

/** Talks to whichever overlay is running (accessibility or "display over other apps"). */
final class Overlays {
    private Overlays() { }

    static boolean running() {
        return CrackService.instance != null || OverlayService.instance != null;
    }

    /** Break the overlay a bit more. Returns false if no overlay is running. */
    static boolean crack() {
        CrackService a = CrackService.instance;
        if (a != null) { a.crack(); return true; }
        OverlayService o = OverlayService.instance;
        if (o != null) { o.crack(); return true; }
        return false;
    }

    static void repair() {
        CrackService a = CrackService.instance;
        if (a != null) a.repair();
        OverlayService o = OverlayService.instance;
        if (o != null) o.repair();
    }

    static void forceShow(boolean on) {
        CrackService a = CrackService.instance;
        if (a != null) a.setForceShow(on);
        OverlayService o = OverlayService.instance;
        if (o != null) o.setForceShow(on);
    }
}
