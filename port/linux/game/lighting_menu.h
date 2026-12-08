#ifndef LIGHTING_MENU_H
#define LIGHTING_MENU_H

/* Group controls stage ON/OFF normally in the menu; no legacy CUSTOM state.
   Return -1 for an unrelated setting, otherwise the operation's success. */
int lighting_menu_text(const char *name, char *text, unsigned int size, int defaults);
int lighting_menu_write(const char *name, const char *value);

/* whether this build has the added lighting (the Android image's stock renderer has not) */
int lighting_menu_available(void);
/* the earlier lighting's per-session force-off switches: none exist now */
int lighting_force_off(const char *name, int off);
int lighting_forced_off(const char *name);

#endif
