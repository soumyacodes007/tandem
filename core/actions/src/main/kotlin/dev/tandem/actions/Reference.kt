package dev.tandem.actions

/** The action language as the model sees it in its instructions. Kept next to the parser. */
const val ACTION_REFERENCE = """open APP                    launch an app by name (open Chrome, open Settings, open WhatsApp)
tap #N                      tap element N from the list (preferred)
tap X,Y                     tap a point on the 0-1000 grid (0,0 top-left, 1000,1000 bottom-right)
double #N | X,Y             double-tap
hold #N | X,Y [MS]          long-press (default 650 ms)
swipe X1,Y1 X2,Y2 [MS]      drag a finger from one point to another
scroll down|up|left|right [#N]   scroll the screen or element N; "down" shows what is further down
type [#N] TEXT              replace the text of field N (or the focused field) with TEXT
press KEY                   back, home, recents, notifications, quick_settings, enter (the keyboard's go/search/send key), power_menu, lock
wait MS                     wait up to 5000 ms for something to load
confirm TEXT                before an irreversible step (send, pay, post, delete): show TEXT with a countdown the user can cancel
say TEXT                    a short message for the user
done TEXT                   the task is finished; TEXT is the answer or a one-line summary
look                        get a screenshot with the next screen (only when the element list is not enough)
Shortcuts (one step, no tapping; prefer them):
alarm H:MM [am|pm] [LABEL]  set an alarm        timer DURATION        e.g. timer 5m, timer 1h30m
url ADDRESS                 open a web page     navigate PLACE        directions in Maps
search_web QUERY            web search          flashlight on|off
dial NUMBER                 open the dialer with a number"""
