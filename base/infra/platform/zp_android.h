/* The parts of the platform layer that Android does in its own way, through the activity of android/. */
#ifndef ZOHAR_ZP_ANDROID_H
#define ZOHAR_ZP_ANDROID_H

#include <SDL3/SDL_video.h>

#include <string>

/* The folder the activity unpacked the program's files into, and the one of settings, saves and data. Both
 * end with a separator. */
std::string zp_android_program_folder();
std::string zp_android_data_folder();
/* The platform library runs: the activity may add its touch gamepad. */
void zp_android_started();
/* The program's window, whose surface zp_android_surface_lock looks at. Null when it goes. */
void zp_android_set_window(SDL_Window *window);

enum { ZP_ANDROID_PICK_FILE = 0, ZP_ANDROID_PICK_FOLDER = 1, ZP_ANDROID_PICK_SAVE = 2 };
/* Shows the system's chooser. chosen is called once, from another thread, with the path of what was chosen
 * or null. */
void zp_android_pick(int kind, const char *default_name, void (*chosen)(void *user, const char *path), void *user);

#endif
