#ifndef VULKAN_BACKEND_H__
#define VULKAN_BACKEND_H__

#include <android/native_window.h>
#include <cstdint>
#include <string>
#include "libretro_vulkan.h"

namespace retrovk {

struct ColorParams {
    float brightness = 0.0f;     // -0.35 .. +0.35
    float contrast = 1.0f;       //  0.50 ..  1.60
    float gamma = 1.0f;          //  0.65 ..  1.60
    float saturation = 1.0f;     //  0.00 ..  1.80
    bool expandTvRange = false;
    bool swapRedBlue = false;

    bool isNeutral() const {
        return !expandTvRange &&
               !swapRedBlue &&
               brightness > -0.005f && brightness < 0.005f &&
               contrast > 0.995f && contrast < 1.005f &&
               gamma > 0.995f && gamma < 1.005f &&
               saturation > 0.995f && saturation < 1.005f;
    }
};

bool is_vulkan_loader_available();

void set_negotiation_interface(const struct retro_hw_render_context_negotiation_interface *iface);
void clear_negotiation_interface();

bool init_context(ANativeWindow *window, int width, int height, std::string &outError);
void resize_swapchain(ANativeWindow *window, int width, int height);
void destroy_context(bool keepInstance);

bool is_ready();
struct retro_hw_render_interface_vulkan *get_render_interface();

void begin_frame();
bool present_frame(
    unsigned frameWidth,
    unsigned frameHeight,
    int aspectMode,
    float coreAspect,
    bool linearFilter,
    bool bottomLeftOrigin,
    const ColorParams &color);

std::string get_device_name();

} // namespace retrovk

#endif
