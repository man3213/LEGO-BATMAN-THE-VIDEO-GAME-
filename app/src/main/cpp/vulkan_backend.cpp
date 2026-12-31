#include "vulkan_backend.h"

#include <android/log.h>
#include <dlfcn.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <mutex>
#include <vector>

#ifdef HAVE_VK_COLOR_SHADERS
#include "present_color_vert_spv.h"
#include "present_color_frag_spv.h"
#endif

#define VK_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RetroBridgeVK", __VA_ARGS__)
#define VK_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RetroBridgeVK", __VA_ARGS__)

namespace retrovk {
namespace {

constexpr uint32_t MAX_FRAMES_IN_FLIGHT = 3;

void *g_vk_lib = nullptr;
PFN_vkGetInstanceProcAddr g_vkGetInstanceProcAddr = nullptr;
PFN_vkCreateInstance g_vkCreateInstance = nullptr;
PFN_vkEnumerateInstanceExtensionProperties g_vkEnumerateInstanceExtensionProperties = nullptr;

// Instance functions
PFN_vkDestroyInstance g_vkDestroyInstance = nullptr;
PFN_vkEnumeratePhysicalDevices g_vkEnumeratePhysicalDevices = nullptr;
PFN_vkGetPhysicalDeviceProperties g_vkGetPhysicalDeviceProperties = nullptr;
PFN_vkGetPhysicalDeviceQueueFamilyProperties g_vkGetPhysicalDeviceQueueFamilyProperties = nullptr;
PFN_vkGetPhysicalDeviceSurfaceSupportKHR g_vkGetPhysicalDeviceSurfaceSupportKHR = nullptr;
PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR g_vkGetPhysicalDeviceSurfaceCapabilitiesKHR = nullptr;
PFN_vkGetPhysicalDeviceSurfaceFormatsKHR g_vkGetPhysicalDeviceSurfaceFormatsKHR = nullptr;
PFN_vkGetPhysicalDeviceSurfacePresentModesKHR g_vkGetPhysicalDeviceSurfacePresentModesKHR = nullptr;
PFN_vkCreateAndroidSurfaceKHR g_vkCreateAndroidSurfaceKHR = nullptr;
PFN_vkDestroySurfaceKHR g_vkDestroySurfaceKHR = nullptr;
PFN_vkCreateDevice g_vkCreateDevice = nullptr;
PFN_vkGetDeviceProcAddr g_vkGetDeviceProcAddr = nullptr;
PFN_vkEnumerateDeviceExtensionProperties g_vkEnumerateDeviceExtensionProperties = nullptr;

// Device functions
PFN_vkDestroyDevice g_vkDestroyDevice = nullptr;
PFN_vkGetDeviceQueue g_vkGetDeviceQueue = nullptr;
PFN_vkDeviceWaitIdle g_vkDeviceWaitIdle = nullptr;
PFN_vkQueueSubmit g_vkQueueSubmit = nullptr;
PFN_vkQueuePresentKHR g_vkQueuePresentKHR = nullptr;
PFN_vkQueueWaitIdle g_vkQueueWaitIdle = nullptr;
PFN_vkCreateSwapchainKHR g_vkCreateSwapchainKHR = nullptr;
PFN_vkDestroySwapchainKHR g_vkDestroySwapchainKHR = nullptr;
PFN_vkGetSwapchainImagesKHR g_vkGetSwapchainImagesKHR = nullptr;
PFN_vkAcquireNextImageKHR g_vkAcquireNextImageKHR = nullptr;
PFN_vkCreateCommandPool g_vkCreateCommandPool = nullptr;
PFN_vkDestroyCommandPool g_vkDestroyCommandPool = nullptr;
PFN_vkAllocateCommandBuffers g_vkAllocateCommandBuffers = nullptr;
PFN_vkResetCommandBuffer g_vkResetCommandBuffer = nullptr;
PFN_vkBeginCommandBuffer g_vkBeginCommandBuffer = nullptr;
PFN_vkEndCommandBuffer g_vkEndCommandBuffer = nullptr;
PFN_vkCreateSemaphore g_vkCreateSemaphore = nullptr;
PFN_vkDestroySemaphore g_vkDestroySemaphore = nullptr;
PFN_vkCreateFence g_vkCreateFence = nullptr;
PFN_vkDestroyFence g_vkDestroyFence = nullptr;
PFN_vkWaitForFences g_vkWaitForFences = nullptr;
PFN_vkResetFences g_vkResetFences = nullptr;
PFN_vkCmdPipelineBarrier g_vkCmdPipelineBarrier = nullptr;
PFN_vkCmdClearColorImage g_vkCmdClearColorImage = nullptr;
PFN_vkCmdBlitImage g_vkCmdBlitImage = nullptr;

#ifdef HAVE_VK_COLOR_SHADERS
PFN_vkCreateImageView g_vkCreateImageView = nullptr;
PFN_vkDestroyImageView g_vkDestroyImageView = nullptr;
PFN_vkCreateRenderPass g_vkCreateRenderPass = nullptr;
PFN_vkDestroyRenderPass g_vkDestroyRenderPass = nullptr;
PFN_vkCreateFramebuffer g_vkCreateFramebuffer = nullptr;
PFN_vkDestroyFramebuffer g_vkDestroyFramebuffer = nullptr;
PFN_vkCreateSampler g_vkCreateSampler = nullptr;
PFN_vkDestroySampler g_vkDestroySampler = nullptr;
PFN_vkCreateDescriptorSetLayout g_vkCreateDescriptorSetLayout = nullptr;
PFN_vkDestroyDescriptorSetLayout g_vkDestroyDescriptorSetLayout = nullptr;
PFN_vkCreateDescriptorPool g_vkCreateDescriptorPool = nullptr;
PFN_vkDestroyDescriptorPool g_vkDestroyDescriptorPool = nullptr;
PFN_vkAllocateDescriptorSets g_vkAllocateDescriptorSets = nullptr;
PFN_vkUpdateDescriptorSets g_vkUpdateDescriptorSets = nullptr;
PFN_vkCreatePipelineLayout g_vkCreatePipelineLayout = nullptr;
PFN_vkDestroyPipelineLayout g_vkDestroyPipelineLayout = nullptr;
PFN_vkCreateShaderModule g_vkCreateShaderModule = nullptr;
PFN_vkDestroyShaderModule g_vkDestroyShaderModule = nullptr;
PFN_vkCreateGraphicsPipelines g_vkCreateGraphicsPipelines = nullptr;
PFN_vkDestroyPipeline g_vkDestroyPipeline = nullptr;
PFN_vkCmdBeginRenderPass g_vkCmdBeginRenderPass = nullptr;
PFN_vkCmdEndRenderPass g_vkCmdEndRenderPass = nullptr;
PFN_vkCmdBindPipeline g_vkCmdBindPipeline = nullptr;
PFN_vkCmdBindDescriptorSets g_vkCmdBindDescriptorSets = nullptr;
PFN_vkCmdPushConstants g_vkCmdPushConstants = nullptr;
PFN_vkCmdSetViewport g_vkCmdSetViewport = nullptr;
PFN_vkCmdSetScissor g_vkCmdSetScissor = nullptr;
PFN_vkCmdDraw g_vkCmdDraw = nullptr;

struct ColorPushConstants {
    float params0[4];
    float params1[4];
    float rect[4];
};
#endif

// Context & Swapchain state
VkInstance g_instance = VK_NULL_HANDLE;
VkPhysicalDevice g_gpu = VK_NULL_HANDLE;
VkDevice g_device = VK_NULL_HANDLE;
VkQueue g_queue = VK_NULL_HANDLE;
uint32_t g_queue_family = 0;
VkSurfaceKHR g_surface = VK_NULL_HANDLE;
VkSwapchainKHR g_swapchain = VK_NULL_HANDLE;
VkFormat g_swap_format = VK_FORMAT_R8G8B8A8_UNORM;
VkExtent2D g_swap_extent = {0, 0};
std::vector<VkImage> g_swap_images;
std::vector<VkImageView> g_swap_views;
std::vector<VkFramebuffer> g_swap_fbs;

#ifdef HAVE_VK_COLOR_SHADERS
VkRenderPass g_render_pass = VK_NULL_HANDLE;
VkDescriptorSetLayout g_desc_layout = VK_NULL_HANDLE;
VkDescriptorPool g_desc_pool = VK_NULL_HANDLE;
VkDescriptorSet g_desc_sets[MAX_FRAMES_IN_FLIGHT] = {};
VkPipelineLayout g_pipeline_layout = VK_NULL_HANDLE;
VkPipeline g_pipeline = VK_NULL_HANDLE;
VkSampler g_sampler_linear = VK_NULL_HANDLE;
VkSampler g_sampler_nearest = VK_NULL_HANDLE;
bool g_color_pipeline_ready = false;
#endif

VkCommandPool g_cmd_pool = VK_NULL_HANDLE;
VkCommandBuffer g_present_cmds[MAX_FRAMES_IN_FLIGHT] = {};
VkSemaphore g_acquire_sems[MAX_FRAMES_IN_FLIGHT] = {};
VkSemaphore g_present_sems[MAX_FRAMES_IN_FLIGHT] = {};
VkFence g_in_flight_fences[MAX_FRAMES_IN_FLIGHT] = {};

uint32_t g_sync_index = 0;
uint32_t g_num_sync_images = MAX_FRAMES_IN_FLIGHT;
uint32_t g_swap_image_index = 0;
bool g_has_acquired = false;
bool g_swapchain_dirty = false;
bool g_swap_supports_transfer_dst = false;
bool g_ready = false;
std::string g_gpu_name;

constexpr uint64_t FENCE_TIMEOUT_NS = 500000000ULL; // 500 ms finite timeout prevents permanent ANR

ANativeWindow *g_window = nullptr;
int g_win_w = 0;
int g_win_h = 0;

std::mutex g_queue_mutex;
const struct retro_hw_render_context_negotiation_interface_vulkan *g_neg_iface = nullptr;
bool g_neg_owns_device = false;

// Per-frame core submission tracking
struct retro_vulkan_image g_core_image = {};
bool g_has_core_image = false;
uint32_t g_core_src_queue_family = VK_QUEUE_FAMILY_IGNORED;
std::vector<VkSemaphore> g_core_wait_sems;
std::vector<VkCommandBuffer> g_core_cmds;
VkSemaphore g_core_signal_sem = VK_NULL_HANDLE;
struct retro_hw_render_interface_vulkan g_iface = {};

template <typename T>
void load_instance_fn(const char *name, T &out) {
    out = reinterpret_cast<T>(g_vkGetInstanceProcAddr(g_instance, name));
}

template <typename T>
void load_device_fn(const char *name, T &out) {
    out = reinterpret_cast<T>(g_vkGetDeviceProcAddr(g_device, name));
}

bool load_vulkan_loader() {
    if (g_vk_lib && g_vkGetInstanceProcAddr) return true;
    g_vk_lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!g_vk_lib) {
        VK_LOGE("dlopen(libvulkan.so) failed: %s", dlerror() ? dlerror() : "unknown");
        return false;
    }
    g_vkGetInstanceProcAddr = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
        dlsym(g_vk_lib, "vkGetInstanceProcAddr"));
    if (!g_vkGetInstanceProcAddr) {
        VK_LOGE("vkGetInstanceProcAddr symbol missing");
        return false;
    }
    g_vkCreateInstance = reinterpret_cast<PFN_vkCreateInstance>(
        g_vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkCreateInstance"));
    g_vkEnumerateInstanceExtensionProperties = reinterpret_cast<PFN_vkEnumerateInstanceExtensionProperties>(
        g_vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceExtensionProperties"));
    return g_vkCreateInstance != nullptr;
}

bool has_instance_ext(const std::vector<VkExtensionProperties> &exts, const char *name) {
    for (const auto &e : exts) {
        if (std::strcmp(e.extensionName, name) == 0) return true;
    }
    return false;
}

bool has_device_ext(VkPhysicalDevice gpu, const char *name) {
    if (!g_vkEnumerateDeviceExtensionProperties) return false;
    uint32_t count = 0;
    g_vkEnumerateDeviceExtensionProperties(gpu, nullptr, &count, nullptr);
    if (count == 0) return false;
    std::vector<VkExtensionProperties> exts(count);
    g_vkEnumerateDeviceExtensionProperties(gpu, nullptr, &count, exts.data());
    for (const auto &e : exts) {
        if (std::strcmp(e.extensionName, name) == 0) return true;
    }
    return false;
}

VkInstance default_create_instance_wrapper(void *, const VkInstanceCreateInfo *ci) {
    VkInstance inst = VK_NULL_HANDLE;
    VkResult res = g_vkCreateInstance(ci, nullptr, &inst);
    if (res != VK_SUCCESS) {
        VK_LOGE("vkCreateInstance failed: %d", static_cast<int>(res));
        return VK_NULL_HANDLE;
    }
    return inst;
}

struct DeviceWrapperOpaque {
    std::vector<const char*> extraExts;
};

VkDevice default_create_device_wrapper(VkPhysicalDevice gpu, void *opaque, const VkDeviceCreateInfo *ci) {
    VkDeviceCreateInfo mod = *ci;
    std::vector<const char*> mergedExts;
    if (ci->ppEnabledExtensionNames && ci->enabledExtensionCount > 0) {
        mergedExts.insert(mergedExts.end(),
                          ci->ppEnabledExtensionNames,
                          ci->ppEnabledExtensionNames + ci->enabledExtensionCount);
    }
    if (opaque) {
        auto *wrap = static_cast<DeviceWrapperOpaque*>(opaque);
        for (const char *req : wrap->extraExts) {
            bool found = false;
            for (const char *cur : mergedExts) {
                if (std::strcmp(cur, req) == 0) {
                    found = true;
                    break;
                }
            }
            if (!found) mergedExts.push_back(req);
        }
    }
    mod.enabledExtensionCount = static_cast<uint32_t>(mergedExts.size());
    mod.ppEnabledExtensionNames = mergedExts.empty() ? nullptr : mergedExts.data();

    VkDevice dev = VK_NULL_HANDLE;
    VkResult res = g_vkCreateDevice(gpu, &mod, nullptr, &dev);
    if (res != VK_SUCCESS) {
        VK_LOGE("vkCreateDevice failed: %d", static_cast<int>(res));
        return VK_NULL_HANDLE;
    }
    return dev;
}

// -------------------------------------------------------------------------
// Libretro Vulkan interface callbacks
// -------------------------------------------------------------------------
void vk_set_image(void *, const struct retro_vulkan_image *image,
                  uint32_t num_semaphores, const VkSemaphore *semaphores,
                  uint32_t src_queue_family) {
    g_core_wait_sems.clear();
    if (image && image->create_info.image != VK_NULL_HANDLE) {
        g_core_image = *image;
        g_has_core_image = true;
        g_core_src_queue_family = src_queue_family;
        if (semaphores && num_semaphores > 0) {
            g_core_wait_sems.assign(semaphores, semaphores + num_semaphores);
        }
    } else {
        g_has_core_image = false;
    }
}

uint32_t vk_get_sync_index(void *) { return g_sync_index; }
uint32_t vk_get_sync_index_mask(void *) { return (1u << g_num_sync_images) - 1u; }

void vk_set_command_buffers(void *, uint32_t num_cmd, const VkCommandBuffer *cmd) {
    g_core_cmds.clear();
    if (cmd && num_cmd > 0) {
        g_core_cmds.assign(cmd, cmd + num_cmd);
    }
}

void vk_wait_sync_index(void *) {
    if (g_device != VK_NULL_HANDLE && g_in_flight_fences[g_sync_index] != VK_NULL_HANDLE && g_vkWaitForFences) {
        g_vkWaitForFences(g_device, 1, &g_in_flight_fences[g_sync_index], VK_TRUE, FENCE_TIMEOUT_NS);
    }
}

void vk_lock_queue(void *) { g_queue_mutex.lock(); }
void vk_unlock_queue(void *) { g_queue_mutex.unlock(); }

void vk_set_signal_semaphore(void *, VkSemaphore sem) {
    g_core_signal_sem = sem;
}

void destroy_color_pipeline() {
#ifdef HAVE_VK_COLOR_SHADERS
    for (auto fb : g_swap_fbs) {
        if (fb != VK_NULL_HANDLE && g_vkDestroyFramebuffer) g_vkDestroyFramebuffer(g_device, fb, nullptr);
    }
    g_swap_fbs.clear();
    for (auto iv : g_swap_views) {
        if (iv != VK_NULL_HANDLE && g_vkDestroyImageView) g_vkDestroyImageView(g_device, iv, nullptr);
    }
    g_swap_views.clear();
    if (g_pipeline != VK_NULL_HANDLE && g_vkDestroyPipeline) g_vkDestroyPipeline(g_device, g_pipeline, nullptr);
    g_pipeline = VK_NULL_HANDLE;
    if (g_pipeline_layout != VK_NULL_HANDLE && g_vkDestroyPipelineLayout) g_vkDestroyPipelineLayout(g_device, g_pipeline_layout, nullptr);
    g_pipeline_layout = VK_NULL_HANDLE;
    if (g_desc_pool != VK_NULL_HANDLE && g_vkDestroyDescriptorPool) g_vkDestroyDescriptorPool(g_device, g_desc_pool, nullptr);
    g_desc_pool = VK_NULL_HANDLE;
    if (g_desc_layout != VK_NULL_HANDLE && g_vkDestroyDescriptorSetLayout) g_vkDestroyDescriptorSetLayout(g_device, g_desc_layout, nullptr);
    g_desc_layout = VK_NULL_HANDLE;
    if (g_sampler_linear != VK_NULL_HANDLE && g_vkDestroySampler) g_vkDestroySampler(g_device, g_sampler_linear, nullptr);
    g_sampler_linear = VK_NULL_HANDLE;
    if (g_sampler_nearest != VK_NULL_HANDLE && g_vkDestroySampler) g_vkDestroySampler(g_device, g_sampler_nearest, nullptr);
    g_sampler_nearest = VK_NULL_HANDLE;
    if (g_render_pass != VK_NULL_HANDLE && g_vkDestroyRenderPass) g_vkDestroyRenderPass(g_device, g_render_pass, nullptr);
    g_render_pass = VK_NULL_HANDLE;
    g_color_pipeline_ready = false;
#endif
}

#ifdef HAVE_VK_COLOR_SHADERS
bool create_color_pipeline() {
    destroy_color_pipeline();
    if (!g_vkCreateRenderPass || !g_vkCreateGraphicsPipelines || !g_vkCreateSampler ||
        !g_vkCreateDescriptorSetLayout || !g_vkCreateDescriptorPool || !g_vkAllocateDescriptorSets ||
        !g_vkCreatePipelineLayout || !g_vkCreateShaderModule || !g_vkCreateImageView ||
        !g_vkCreateFramebuffer) {
        return false;
    }

    VkAttachmentDescription colorAtt = {};
    colorAtt.format = g_swap_format;
    colorAtt.samples = VK_SAMPLE_COUNT_1_BIT;
    colorAtt.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    colorAtt.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    colorAtt.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    colorAtt.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    colorAtt.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    colorAtt.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

    VkAttachmentReference colorRef = {};
    colorRef.attachment = 0;
    colorRef.layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

    VkSubpassDescription subpass = {};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &colorRef;

    VkSubpassDependency dep = {};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL;
    dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;

    VkRenderPassCreateInfo rpInfo = {};
    rpInfo.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
    rpInfo.attachmentCount = 1;
    rpInfo.pAttachments = &colorAtt;
    rpInfo.subpassCount = 1;
    rpInfo.pSubpasses = &subpass;
    rpInfo.dependencyCount = 1;
    rpInfo.pDependencies = &dep;
    if (g_vkCreateRenderPass(g_device, &rpInfo, nullptr, &g_render_pass) != VK_SUCCESS) {
        return false;
    }

    VkDescriptorSetLayoutBinding bind = {};
    bind.binding = 0;
    bind.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    bind.descriptorCount = 1;
    bind.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;

    VkDescriptorSetLayoutCreateInfo dslInfo = {};
    dslInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    dslInfo.bindingCount = 1;
    dslInfo.pBindings = &bind;
    if (g_vkCreateDescriptorSetLayout(g_device, &dslInfo, nullptr, &g_desc_layout) != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    VkDescriptorPoolSize poolSize = {};
    poolSize.type = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    poolSize.descriptorCount = MAX_FRAMES_IN_FLIGHT;
    VkDescriptorPoolCreateInfo dpInfo = {};
    dpInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dpInfo.maxSets = MAX_FRAMES_IN_FLIGHT;
    dpInfo.poolSizeCount = 1;
    dpInfo.pPoolSizes = &poolSize;
    if (g_vkCreateDescriptorPool(g_device, &dpInfo, nullptr, &g_desc_pool) != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    VkDescriptorSetLayout layouts[MAX_FRAMES_IN_FLIGHT];
    for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; ++i) layouts[i] = g_desc_layout;
    VkDescriptorSetAllocateInfo dsAlloc = {};
    dsAlloc.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAlloc.descriptorPool = g_desc_pool;
    dsAlloc.descriptorSetCount = MAX_FRAMES_IN_FLIGHT;
    dsAlloc.pSetLayouts = layouts;
    if (g_vkAllocateDescriptorSets(g_device, &dsAlloc, g_desc_sets) != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    VkPushConstantRange pcr = {};
    pcr.stageFlags = VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
    pcr.offset = 0;
    pcr.size = sizeof(ColorPushConstants);

    VkPipelineLayoutCreateInfo plInfo = {};
    plInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    plInfo.setLayoutCount = 1;
    plInfo.pSetLayouts = &g_desc_layout;
    plInfo.pushConstantRangeCount = 1;
    plInfo.pPushConstantRanges = &pcr;
    if (g_vkCreatePipelineLayout(g_device, &plInfo, nullptr, &g_pipeline_layout) != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    VkShaderModuleCreateInfo vsInfo = {};
    vsInfo.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    vsInfo.codeSize = sizeof(kPresentColorVertSpv);
    vsInfo.pCode = kPresentColorVertSpv;
    VkShaderModule vs = VK_NULL_HANDLE;
    if (g_vkCreateShaderModule(g_device, &vsInfo, nullptr, &vs) != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    VkShaderModuleCreateInfo fsInfo = {};
    fsInfo.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    fsInfo.codeSize = sizeof(kPresentColorFragSpv);
    fsInfo.pCode = kPresentColorFragSpv;
    VkShaderModule fs = VK_NULL_HANDLE;
    if (g_vkCreateShaderModule(g_device, &fsInfo, nullptr, &fs) != VK_SUCCESS) {
        g_vkDestroyShaderModule(g_device, vs, nullptr);
        destroy_color_pipeline();
        return false;
    }

    VkPipelineShaderStageCreateInfo stages[2] = {};
    stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = vs;
    stages[0].pName = "main";
    stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = fs;
    stages[1].pName = "main";

    VkPipelineVertexInputStateCreateInfo vi = {};
    vi.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia = {};
    ia.sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO;
    ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;

    VkPipelineViewportStateCreateInfo vp = {};
    vp.sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO;
    vp.viewportCount = 1;
    vp.scissorCount = 1;

    VkPipelineRasterizationStateCreateInfo rs = {};
    rs.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
    rs.polygonMode = VK_POLYGON_MODE_FILL;
    rs.cullMode = VK_CULL_MODE_NONE;
    rs.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
    rs.lineWidth = 1.0f;

    VkPipelineMultisampleStateCreateInfo ms = {};
    ms.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO;
    ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;

    VkPipelineColorBlendAttachmentState cba = {};
    cba.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
                         VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo cb = {};
    cb.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO;
    cb.attachmentCount = 1;
    cb.pAttachments = &cba;

    VkDynamicState dynStates[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds = {};
    ds.sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO;
    ds.dynamicStateCount = 2;
    ds.pDynamicStates = dynStates;

    VkGraphicsPipelineCreateInfo gpInfo = {};
    gpInfo.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    gpInfo.stageCount = 2;
    gpInfo.pStages = stages;
    gpInfo.pVertexInputState = &vi;
    gpInfo.pInputAssemblyState = &ia;
    gpInfo.pViewportState = &vp;
    gpInfo.pRasterizationState = &rs;
    gpInfo.pMultisampleState = &ms;
    gpInfo.pColorBlendState = &cb;
    gpInfo.pDynamicState = &ds;
    gpInfo.layout = g_pipeline_layout;
    gpInfo.renderPass = g_render_pass;
    gpInfo.subpass = 0;

    VkResult pipeRes = g_vkCreateGraphicsPipelines(g_device, VK_NULL_HANDLE, 1, &gpInfo, nullptr, &g_pipeline);
    g_vkDestroyShaderModule(g_device, vs, nullptr);
    g_vkDestroyShaderModule(g_device, fs, nullptr);
    if (pipeRes != VK_SUCCESS) {
        destroy_color_pipeline();
        return false;
    }

    auto makeSampler = [&](VkFilter filter, VkSampler &out) -> bool {
        VkSamplerCreateInfo si = {};
        si.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
        si.magFilter = filter;
        si.minFilter = filter;
        si.addressModeU = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        si.addressModeV = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        si.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        si.maxLod = 1.0f;
        return g_vkCreateSampler(g_device, &si, nullptr, &out) == VK_SUCCESS;
    };
    if (!makeSampler(VK_FILTER_LINEAR, g_sampler_linear) ||
        !makeSampler(VK_FILTER_NEAREST, g_sampler_nearest)) {
        destroy_color_pipeline();
        return false;
    }

    g_swap_views.resize(g_swap_images.size(), VK_NULL_HANDLE);
    g_swap_fbs.resize(g_swap_images.size(), VK_NULL_HANDLE);
    for (size_t i = 0; i < g_swap_images.size(); ++i) {
        VkImageViewCreateInfo ivInfo = {};
        ivInfo.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        ivInfo.image = g_swap_images[i];
        ivInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
        ivInfo.format = g_swap_format;
        ivInfo.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
        ivInfo.subresourceRange.levelCount = 1;
        ivInfo.subresourceRange.layerCount = 1;
        if (g_vkCreateImageView(g_device, &ivInfo, nullptr, &g_swap_views[i]) != VK_SUCCESS) {
            destroy_color_pipeline();
            return false;
        }
        VkFramebufferCreateInfo fbInfo = {};
        fbInfo.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fbInfo.renderPass = g_render_pass;
        fbInfo.attachmentCount = 1;
        fbInfo.pAttachments = &g_swap_views[i];
        fbInfo.width = g_swap_extent.width;
        fbInfo.height = g_swap_extent.height;
        fbInfo.layers = 1;
        if (g_vkCreateFramebuffer(g_device, &fbInfo, nullptr, &g_swap_fbs[i]) != VK_SUCCESS) {
            destroy_color_pipeline();
            return false;
        }
    }

    g_color_pipeline_ready = true;
    VK_LOGI("Vulkan color-correction shader pipeline ready");
    return true;
}
#endif

void destroy_swapchain() {
    destroy_color_pipeline();
    if (g_swapchain != VK_NULL_HANDLE && g_vkDestroySwapchainKHR && g_device != VK_NULL_HANDLE) {
        g_vkDestroySwapchainKHR(g_device, g_swapchain, nullptr);
    }
    g_swapchain = VK_NULL_HANDLE;
    g_swap_images.clear();
    g_has_acquired = false;
}

bool create_swapchain(int reqW, int reqH) {
    if (!g_surface || !g_gpu || !g_device) return false;
    destroy_swapchain();

    VkSurfaceCapabilitiesKHR caps = {};
    if (g_vkGetPhysicalDeviceSurfaceCapabilitiesKHR(g_gpu, g_surface, &caps) != VK_SUCCESS) {
        return false;
    }

    uint32_t fmtCount = 0;
    g_vkGetPhysicalDeviceSurfaceFormatsKHR(g_gpu, g_surface, &fmtCount, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(fmtCount);
    if (fmtCount > 0) {
        g_vkGetPhysicalDeviceSurfaceFormatsKHR(g_gpu, g_surface, &fmtCount, formats.data());
    }
    VkSurfaceFormatKHR chosen = {VK_FORMAT_R8G8B8A8_UNORM, VK_COLOR_SPACE_SRGB_NONLINEAR_KHR};
    if (!formats.empty()) {
        chosen = formats[0];
        for (const auto &f : formats) {
            if (f.format == VK_FORMAT_R8G8B8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                chosen = f;
                break;
            }
            if (f.format == VK_FORMAT_B8G8R8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                chosen = f;
            }
        }
    }
    g_swap_format = chosen.format;

    VkExtent2D extent = caps.currentExtent;
    if (extent.width == UINT32_MAX || extent.width == 0 || extent.height == 0) {
        extent.width = std::clamp(static_cast<uint32_t>(std::max(reqW, 64)),
                                  caps.minImageExtent.width, caps.maxImageExtent.width);
        extent.height = std::clamp(static_cast<uint32_t>(std::max(reqH, 64)),
                                   caps.minImageExtent.height, caps.maxImageExtent.height);
    }
    g_swap_extent = extent;

    uint32_t imgCount = std::max(caps.minImageCount, MAX_FRAMES_IN_FLIGHT);
    if (caps.maxImageCount > 0 && imgCount > caps.maxImageCount) {
        imgCount = caps.maxImageCount;
    }

    VkCompositeAlphaFlagBitsKHR alpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    if (!(caps.supportedCompositeAlpha & alpha)) {
        alpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    }

    VkSwapchainCreateInfoKHR sci = {};
    sci.sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
    sci.surface = g_surface;
    sci.minImageCount = imgCount;
    sci.imageFormat = chosen.format;
    sci.imageColorSpace = chosen.colorSpace;
    sci.imageExtent = extent;
    sci.imageArrayLayers = 1;
    VkImageUsageFlags usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    g_swap_supports_transfer_dst = (caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT) != 0;
    if (g_swap_supports_transfer_dst) {
        usage |= VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    }
    sci.imageUsage = usage;
    sci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    sci.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
        ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : caps.currentTransform;
    sci.compositeAlpha = alpha;
    sci.presentMode = VK_PRESENT_MODE_FIFO_KHR; // VSync rock-solid, zero tearing
    sci.clipped = VK_TRUE;

    if (g_vkCreateSwapchainKHR(g_device, &sci, nullptr, &g_swapchain) != VK_SUCCESS) {
        VK_LOGE("vkCreateSwapchainKHR failed");
        return false;
    }

    uint32_t actualCount = 0;
    g_vkGetSwapchainImagesKHR(g_device, g_swapchain, &actualCount, nullptr);
    g_swap_images.resize(actualCount);
    g_vkGetSwapchainImagesKHR(g_device, g_swapchain, &actualCount, g_swap_images.data());
    g_num_sync_images = std::clamp(actualCount, 1u, MAX_FRAMES_IN_FLIGHT);
    g_swapchain_dirty = false;

#ifdef HAVE_VK_COLOR_SHADERS
    if (!create_color_pipeline()) {
        VK_LOGI("Vulkan color shader pipeline unavailable; using zero-copy vkCmdBlitImage");
    }
#endif
    VK_LOGI("Vulkan swapchain ready: %ux%u format=%d images=%u",
            extent.width, extent.height, static_cast<int>(chosen.format), actualCount);
    return true;
}

void cmd_image_barrier_qf(VkCommandBuffer cmd, VkImage img,
                          VkImageLayout oldLayout, VkImageLayout newLayout,
                          VkAccessFlags srcAccess, VkAccessFlags dstAccess,
                          VkPipelineStageFlags srcStage, VkPipelineStageFlags dstStage,
                          uint32_t srcQueueFamily, uint32_t dstQueueFamily) {
    VkImageMemoryBarrier b = {};
    b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    b.srcAccessMask = srcAccess;
    b.dstAccessMask = dstAccess;
    b.oldLayout = oldLayout;
    b.newLayout = newLayout;
    b.srcQueueFamilyIndex = srcQueueFamily;
    b.dstQueueFamilyIndex = dstQueueFamily;
    b.image = img;
    b.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    b.subresourceRange.levelCount = 1;
    b.subresourceRange.layerCount = 1;
    g_vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, 0, nullptr, 0, nullptr, 1, &b);
}

void cmd_image_barrier(VkCommandBuffer cmd, VkImage img,
                       VkImageLayout oldLayout, VkImageLayout newLayout,
                       VkAccessFlags srcAccess, VkAccessFlags dstAccess,
                       VkPipelineStageFlags srcStage, VkPipelineStageFlags dstStage) {
    cmd_image_barrier_qf(cmd, img, oldLayout, newLayout, srcAccess, dstAccess,
                         srcStage, dstStage, VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED);
}

void fill_interface() {
    g_iface = {};
    g_iface.interface_type = RETRO_HW_RENDER_INTERFACE_VULKAN;
    g_iface.interface_version = RETRO_HW_RENDER_INTERFACE_VULKAN_VERSION;
    g_iface.handle = &g_iface;
    g_iface.instance = g_instance;
    g_iface.gpu = g_gpu;
    g_iface.device = g_device;
    g_iface.get_device_proc_addr = g_vkGetDeviceProcAddr;
    g_iface.get_instance_proc_addr = g_vkGetInstanceProcAddr;
    g_iface.queue = g_queue;
    g_iface.queue_index = g_queue_family;
    g_iface.set_image = vk_set_image;
    g_iface.get_sync_index = vk_get_sync_index;
    g_iface.get_sync_index_mask = vk_get_sync_index_mask;
    g_iface.set_command_buffers = vk_set_command_buffers;
    g_iface.wait_sync_index = vk_wait_sync_index;
    g_iface.lock_queue = vk_lock_queue;
    g_iface.unlock_queue = vk_unlock_queue;
    g_iface.set_signal_semaphore = vk_set_signal_semaphore;
}

} // namespace

bool is_vulkan_loader_available() {
    return load_vulkan_loader();
}

void set_negotiation_interface(const struct retro_hw_render_context_negotiation_interface *iface) {
    if (iface && iface->interface_type == RETRO_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_VULKAN) {
        g_neg_iface = reinterpret_cast<const struct retro_hw_render_context_negotiation_interface_vulkan*>(iface);
        VK_LOGI("Vulkan context negotiation interface registered (version=%u)", iface->interface_version);
    } else {
        g_neg_iface = nullptr;
    }
}

void clear_negotiation_interface() {
    g_neg_iface = nullptr;
}

bool init_context(ANativeWindow *window, int width, int height, std::string &outError) {
    if (!window) {
        outError = "Surface Android untuk Vulkan kosong.";
        return false;
    }
    if (!load_vulkan_loader()) {
        outError = "Driver Vulkan (libvulkan.so) tidak ditemukan pada perangkat ini.";
        return false;
    }

    g_window = window;
    g_win_w = width;
    g_win_h = height;

    // 1. Instance creation (respects core negotiation interface v2 create_instance if supplied)
    uint32_t extCount = 0;
    if (g_vkEnumerateInstanceExtensionProperties) {
        g_vkEnumerateInstanceExtensionProperties(nullptr, &extCount, nullptr);
    }
    std::vector<VkExtensionProperties> availExts(extCount);
    if (extCount > 0 && g_vkEnumerateInstanceExtensionProperties) {
        g_vkEnumerateInstanceExtensionProperties(nullptr, &extCount, availExts.data());
    }
    if (!has_instance_ext(availExts, VK_KHR_SURFACE_EXTENSION_NAME) ||
        !has_instance_ext(availExts, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME)) {
        outError = "Ekstensi Vulkan Android surface tidak tersedia.";
        return false;
    }

    const VkApplicationInfo *coreApp = nullptr;
    if (g_neg_iface && g_neg_iface->interface_version >= 1 && g_neg_iface->get_application_info) {
        coreApp = g_neg_iface->get_application_info();
    }
    VkApplicationInfo defaultApp = {};
    defaultApp.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    defaultApp.pApplicationName = "LegoBatmanPS2";
    defaultApp.applicationVersion = VK_MAKE_VERSION(1, 0, 0);
    defaultApp.pEngineName = "RetroBridgePS2";
    defaultApp.engineVersion = VK_MAKE_VERSION(1, 0, 0);
    defaultApp.apiVersion = VK_API_VERSION_1_1;
    const VkApplicationInfo *appInfo = coreApp ? coreApp : &defaultApp;

    if (g_instance == VK_NULL_HANDLE) {
        if (g_neg_iface && g_neg_iface->interface_version >= 2 && g_neg_iface->create_instance) {
            g_instance = g_neg_iface->create_instance(
                g_vkGetInstanceProcAddr, appInfo, default_create_instance_wrapper, nullptr);
        }
        if (g_instance == VK_NULL_HANDLE) {
            const char *exts[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
            VkInstanceCreateInfo ci = {};
            ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
            ci.pApplicationInfo = appInfo;
            ci.enabledExtensionCount = 2;
            ci.ppEnabledExtensionNames = exts;
            if (g_vkCreateInstance(&ci, nullptr, &g_instance) != VK_SUCCESS) {
                outError = "Gagal membuat VkInstance pada GPU ini.";
                return false;
            }
        }
    } else {
        VK_LOGI("Reusing existing VkInstance across Android surface recreate");
    }

    load_instance_fn("vkDestroyInstance", g_vkDestroyInstance);
    load_instance_fn("vkEnumeratePhysicalDevices", g_vkEnumeratePhysicalDevices);
    load_instance_fn("vkGetPhysicalDeviceProperties", g_vkGetPhysicalDeviceProperties);
    load_instance_fn("vkGetPhysicalDeviceQueueFamilyProperties", g_vkGetPhysicalDeviceQueueFamilyProperties);
    load_instance_fn("vkGetPhysicalDeviceSurfaceSupportKHR", g_vkGetPhysicalDeviceSurfaceSupportKHR);
    load_instance_fn("vkGetPhysicalDeviceSurfaceCapabilitiesKHR", g_vkGetPhysicalDeviceSurfaceCapabilitiesKHR);
    load_instance_fn("vkGetPhysicalDeviceSurfaceFormatsKHR", g_vkGetPhysicalDeviceSurfaceFormatsKHR);
    load_instance_fn("vkGetPhysicalDeviceSurfacePresentModesKHR", g_vkGetPhysicalDeviceSurfacePresentModesKHR);
    load_instance_fn("vkCreateAndroidSurfaceKHR", g_vkCreateAndroidSurfaceKHR);
    load_instance_fn("vkDestroySurfaceKHR", g_vkDestroySurfaceKHR);
    load_instance_fn("vkCreateDevice", g_vkCreateDevice);
    load_instance_fn("vkGetDeviceProcAddr", g_vkGetDeviceProcAddr);
    load_instance_fn("vkEnumerateDeviceExtensionProperties", g_vkEnumerateDeviceExtensionProperties);

    if (!g_vkCreateAndroidSurfaceKHR || !g_vkEnumeratePhysicalDevices || !g_vkCreateDevice || !g_vkGetDeviceProcAddr) {
        outError = "Fungsi inti Vulkan tidak lengkap di driver GPU.";
        destroy_context(false);
        return false;
    }

    // 2. Android Surface
    VkAndroidSurfaceCreateInfoKHR surfInfo = {};
    surfInfo.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    surfInfo.window = window;
    if (g_vkCreateAndroidSurfaceKHR(g_instance, &surfInfo, nullptr, &g_surface) != VK_SUCCESS) {
        outError = "Gagal membuat Android Vulkan surface.";
        destroy_context(false);
        return false;
    }

    // 3. Pick physical device supporting Vulkan >= 1.1 & swapchain
    uint32_t gpuCount = 0;
    g_vkEnumeratePhysicalDevices(g_instance, &gpuCount, nullptr);
    if (gpuCount == 0) {
        outError = "Tidak ada GPU Vulkan yang terdeteksi.";
        destroy_context(false);
        return false;
    }
    std::vector<VkPhysicalDevice> gpus(gpuCount);
    g_vkEnumeratePhysicalDevices(g_instance, &gpuCount, gpus.data());

    for (auto candidate : gpus) {
        VkPhysicalDeviceProperties props = {};
        g_vkGetPhysicalDeviceProperties(candidate, &props);
        if (props.apiVersion < VK_API_VERSION_1_1) continue;
        if (!has_device_ext(candidate, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) continue;
        uint32_t qCount = 0;
        g_vkGetPhysicalDeviceQueueFamilyProperties(candidate, &qCount, nullptr);
        std::vector<VkQueueFamilyProperties> qProps(qCount);
        g_vkGetPhysicalDeviceQueueFamilyProperties(candidate, &qCount, qProps.data());
        for (uint32_t q = 0; q < qCount; ++q) {
            VkBool32 canPresent = VK_FALSE;
            g_vkGetPhysicalDeviceSurfaceSupportKHR(candidate, q, g_surface, &canPresent);
            if ((qProps[q].queueFlags & VK_QUEUE_GRAPHICS_BIT) && canPresent) {
                g_gpu = candidate;
                g_queue_family = q;
                g_gpu_name = props.deviceName;
                break;
            }
        }
        if (g_gpu != VK_NULL_HANDLE) break;
    }

    if (g_gpu == VK_NULL_HANDLE) {
        outError = "GPU tidak memenuhi syarat Vulkan 1.1 + Swapchain.";
        destroy_context(false);
        return false;
    }

    // 4. Create logical device (respects core negotiation interface v2/v1)
    bool deviceOk = false;
    g_neg_owns_device = false;
    struct retro_vulkan_context rctx = {};
    if (g_neg_iface && g_neg_iface->interface_version >= 2 && g_neg_iface->create_device2) {
        DeviceWrapperOpaque wrap;
        wrap.extraExts.push_back(VK_KHR_SWAPCHAIN_EXTENSION_NAME);
        deviceOk = g_neg_iface->create_device2(
            &rctx, g_instance, g_gpu, g_surface,
            g_vkGetInstanceProcAddr, default_create_device_wrapper, &wrap);
        if (deviceOk) g_neg_owns_device = true;
    } else if (g_neg_iface && g_neg_iface->interface_version >= 1 && g_neg_iface->create_device) {
        const char *devExts[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
        deviceOk = g_neg_iface->create_device(
            &rctx, g_instance, g_gpu, g_surface,
            g_vkGetInstanceProcAddr, devExts, 1, nullptr, 0, nullptr);
        if (deviceOk) g_neg_owns_device = true;
    }

    if (deviceOk && rctx.device != VK_NULL_HANDLE && rctx.queue != VK_NULL_HANDLE) {
        g_gpu = rctx.gpu ? rctx.gpu : g_gpu;
        g_device = rctx.device;
        g_queue = rctx.queue;
        g_queue_family = rctx.queue_family_index;
    } else {
        float prio = 1.0f;
        VkDeviceQueueCreateInfo qci = {};
        qci.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
        qci.queueFamilyIndex = g_queue_family;
        qci.queueCount = 1;
        qci.pQueuePriorities = &prio;

        const char *devExts[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
        VkDeviceCreateInfo dci = {};
        dci.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
        dci.queueCreateInfoCount = 1;
        dci.pQueueCreateInfos = &qci;
        dci.enabledExtensionCount = 1;
        dci.ppEnabledExtensionNames = devExts;
        if (g_vkCreateDevice(g_gpu, &dci, nullptr, &g_device) != VK_SUCCESS) {
            outError = "Gagal membuat VkDevice logis.";
            destroy_context(false);
            return false;
        }
    }

    load_device_fn("vkDestroyDevice", g_vkDestroyDevice);
    load_device_fn("vkGetDeviceQueue", g_vkGetDeviceQueue);
    load_device_fn("vkDeviceWaitIdle", g_vkDeviceWaitIdle);
    load_device_fn("vkQueueSubmit", g_vkQueueSubmit);
    load_device_fn("vkQueuePresentKHR", g_vkQueuePresentKHR);
    load_device_fn("vkQueueWaitIdle", g_vkQueueWaitIdle);
    load_device_fn("vkCreateSwapchainKHR", g_vkCreateSwapchainKHR);
    load_device_fn("vkDestroySwapchainKHR", g_vkDestroySwapchainKHR);
    load_device_fn("vkGetSwapchainImagesKHR", g_vkGetSwapchainImagesKHR);
    load_device_fn("vkAcquireNextImageKHR", g_vkAcquireNextImageKHR);
    load_device_fn("vkCreateCommandPool", g_vkCreateCommandPool);
    load_device_fn("vkDestroyCommandPool", g_vkDestroyCommandPool);
    load_device_fn("vkAllocateCommandBuffers", g_vkAllocateCommandBuffers);
    load_device_fn("vkResetCommandBuffer", g_vkResetCommandBuffer);
    load_device_fn("vkBeginCommandBuffer", g_vkBeginCommandBuffer);
    load_device_fn("vkEndCommandBuffer", g_vkEndCommandBuffer);
    load_device_fn("vkCreateSemaphore", g_vkCreateSemaphore);
    load_device_fn("vkDestroySemaphore", g_vkDestroySemaphore);
    load_device_fn("vkCreateFence", g_vkCreateFence);
    load_device_fn("vkDestroyFence", g_vkDestroyFence);
    load_device_fn("vkWaitForFences", g_vkWaitForFences);
    load_device_fn("vkResetFences", g_vkResetFences);
    load_device_fn("vkCmdPipelineBarrier", g_vkCmdPipelineBarrier);
    load_device_fn("vkCmdClearColorImage", g_vkCmdClearColorImage);
    load_device_fn("vkCmdBlitImage", g_vkCmdBlitImage);

#ifdef HAVE_VK_COLOR_SHADERS
    load_device_fn("vkCreateImageView", g_vkCreateImageView);
    load_device_fn("vkDestroyImageView", g_vkDestroyImageView);
    load_device_fn("vkCreateRenderPass", g_vkCreateRenderPass);
    load_device_fn("vkDestroyRenderPass", g_vkDestroyRenderPass);
    load_device_fn("vkCreateFramebuffer", g_vkCreateFramebuffer);
    load_device_fn("vkDestroyFramebuffer", g_vkDestroyFramebuffer);
    load_device_fn("vkCreateSampler", g_vkCreateSampler);
    load_device_fn("vkDestroySampler", g_vkDestroySampler);
    load_device_fn("vkCreateDescriptorSetLayout", g_vkCreateDescriptorSetLayout);
    load_device_fn("vkDestroyDescriptorSetLayout", g_vkDestroyDescriptorSetLayout);
    load_device_fn("vkCreateDescriptorPool", g_vkCreateDescriptorPool);
    load_device_fn("vkDestroyDescriptorPool", g_vkDestroyDescriptorPool);
    load_device_fn("vkAllocateDescriptorSets", g_vkAllocateDescriptorSets);
    load_device_fn("vkUpdateDescriptorSets", g_vkUpdateDescriptorSets);
    load_device_fn("vkCreatePipelineLayout", g_vkCreatePipelineLayout);
    load_device_fn("vkDestroyPipelineLayout", g_vkDestroyPipelineLayout);
    load_device_fn("vkCreateShaderModule", g_vkCreateShaderModule);
    load_device_fn("vkDestroyShaderModule", g_vkDestroyShaderModule);
    load_device_fn("vkCreateGraphicsPipelines", g_vkCreateGraphicsPipelines);
    load_device_fn("vkDestroyPipeline", g_vkDestroyPipeline);
    load_device_fn("vkCmdBeginRenderPass", g_vkCmdBeginRenderPass);
    load_device_fn("vkCmdEndRenderPass", g_vkCmdEndRenderPass);
    load_device_fn("vkCmdBindPipeline", g_vkCmdBindPipeline);
    load_device_fn("vkCmdBindDescriptorSets", g_vkCmdBindDescriptorSets);
    load_device_fn("vkCmdPushConstants", g_vkCmdPushConstants);
    load_device_fn("vkCmdSetViewport", g_vkCmdSetViewport);
    load_device_fn("vkCmdSetScissor", g_vkCmdSetScissor);
    load_device_fn("vkCmdDraw", g_vkCmdDraw);
#endif

    if (g_queue == VK_NULL_HANDLE) {
        g_vkGetDeviceQueue(g_device, g_queue_family, 0, &g_queue);
    }

    // 5. Command pool, buffers, semaphores & fences
    VkCommandPoolCreateInfo cpInfo = {};
    cpInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cpInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cpInfo.queueFamilyIndex = g_queue_family;
    if (g_vkCreateCommandPool(g_device, &cpInfo, nullptr, &g_cmd_pool) != VK_SUCCESS) {
        outError = "Gagal membuat Vulkan command pool.";
        destroy_context(false);
        return false;
    }

    VkCommandBufferAllocateInfo cbInfo = {};
    cbInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cbInfo.commandPool = g_cmd_pool;
    cbInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cbInfo.commandBufferCount = MAX_FRAMES_IN_FLIGHT;
    if (g_vkAllocateCommandBuffers(g_device, &cbInfo, g_present_cmds) != VK_SUCCESS) {
        outError = "Gagal mengalokasi command buffer Vulkan.";
        destroy_context(false);
        return false;
    }

    for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; ++i) {
        VkSemaphoreCreateInfo si = {};
        si.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
        VkFenceCreateInfo fi = {};
        fi.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
        fi.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        if (g_vkCreateSemaphore(g_device, &si, nullptr, &g_acquire_sems[i]) != VK_SUCCESS ||
            g_vkCreateSemaphore(g_device, &si, nullptr, &g_present_sems[i]) != VK_SUCCESS ||
            g_vkCreateFence(g_device, &fi, nullptr, &g_in_flight_fences[i]) != VK_SUCCESS) {
            outError = "Gagal membuat sinkronisasi Vulkan.";
            destroy_context(false);
            return false;
        }
    }

    if (!create_swapchain(width, height)) {
        outError = "Gagal membuat Vulkan swapchain pada permukaan layar.";
        destroy_context(false);
        return false;
    }

    fill_interface();
    g_sync_index = 0;
    g_ready = true;
    VK_LOGI("Vulkan zero-copy context ready on GPU: %s (queueFamily=%u)", g_gpu_name.c_str(), g_queue_family);
    return true;
}

void resize_swapchain(ANativeWindow *window, int width, int height) {
    if (window) g_window = window;
    g_win_w = width;
    g_win_h = height;
    g_swapchain_dirty = true;
}

void destroy_context(bool keepInstance) {
    g_ready = false;
    g_has_core_image = false;
    g_core_wait_sems.clear();
    g_core_cmds.clear();
    g_core_signal_sem = VK_NULL_HANDLE;

    if (g_device != VK_NULL_HANDLE && g_vkDeviceWaitIdle) {
        g_vkDeviceWaitIdle(g_device);
    }
    destroy_swapchain();

    if (g_device != VK_NULL_HANDLE) {
        for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; ++i) {
            if (g_acquire_sems[i] && g_vkDestroySemaphore) g_vkDestroySemaphore(g_device, g_acquire_sems[i], nullptr);
            if (g_present_sems[i] && g_vkDestroySemaphore) g_vkDestroySemaphore(g_device, g_present_sems[i], nullptr);
            if (g_in_flight_fences[i] && g_vkDestroyFence) g_vkDestroyFence(g_device, g_in_flight_fences[i], nullptr);
            g_acquire_sems[i] = VK_NULL_HANDLE;
            g_present_sems[i] = VK_NULL_HANDLE;
            g_in_flight_fences[i] = VK_NULL_HANDLE;
        }
        if (g_cmd_pool && g_vkDestroyCommandPool) {
            g_vkDestroyCommandPool(g_device, g_cmd_pool, nullptr);
            g_cmd_pool = VK_NULL_HANDLE;
        }
        if (g_neg_owns_device && g_neg_iface && g_neg_iface->destroy_device) {
            g_neg_iface->destroy_device();
        } else if (g_vkDestroyDevice) {
            g_vkDestroyDevice(g_device, nullptr);
        }
        g_device = VK_NULL_HANDLE;
        g_queue = VK_NULL_HANDLE;
        g_neg_owns_device = false;
    }

    if (g_surface != VK_NULL_HANDLE && g_instance != VK_NULL_HANDLE && g_vkDestroySurfaceKHR) {
        g_vkDestroySurfaceKHR(g_instance, g_surface, nullptr);
        g_surface = VK_NULL_HANDLE;
    }
    if (!keepInstance && g_instance != VK_NULL_HANDLE && g_vkDestroyInstance) {
        g_vkDestroyInstance(g_instance, nullptr);
        g_instance = VK_NULL_HANDLE;
    }
    g_gpu = VK_NULL_HANDLE;
}

bool is_ready() { return g_ready; }

struct retro_hw_render_interface_vulkan *get_render_interface() {
    return g_ready ? &g_iface : nullptr;
}

void begin_frame() {
    if (!g_ready) return;
    if (g_swapchain_dirty && g_window && g_win_w > 0 && g_win_h > 0) {
        std::lock_guard<std::mutex> lock(g_queue_mutex);
        if (g_device != VK_NULL_HANDLE && g_vkDeviceWaitIdle) {
            g_vkDeviceWaitIdle(g_device);
        }
        create_swapchain(g_win_w, g_win_h);
    }
    g_has_core_image = false;
    g_core_wait_sems.clear();
    g_core_cmds.clear();
    g_core_signal_sem = VK_NULL_HANDLE;
    g_has_acquired = false;
    if (g_in_flight_fences[g_sync_index] != VK_NULL_HANDLE && g_vkWaitForFences) {
        VkResult wr = g_vkWaitForFences(g_device, 1, &g_in_flight_fences[g_sync_index], VK_TRUE, FENCE_TIMEOUT_NS);
        if (wr == VK_TIMEOUT) {
            VK_LOGE("vkWaitForFences timed out on slot %u; marking swapchain dirty", g_sync_index);
            g_swapchain_dirty = true;
        }
    }
}

bool present_frame(
    unsigned frameWidth,
    unsigned frameHeight,
    int aspectMode,
    float coreAspect,
    bool linearFilter,
    bool bottomLeftOrigin,
    const ColorParams &color) {
    if (!g_ready || g_swapchain == VK_NULL_HANDLE || !g_has_core_image) {
        return false;
    }

    const uint32_t slot = g_sync_index;
    VkResult acq = g_vkAcquireNextImageKHR(
        g_device, g_swapchain, FENCE_TIMEOUT_NS, g_acquire_sems[slot], VK_NULL_HANDLE, &g_swap_image_index);
    if (acq == VK_ERROR_OUT_OF_DATE_KHR) {
        g_swapchain_dirty = true;
        return false;
    }
    if (acq != VK_SUCCESS && acq != VK_SUBOPTIMAL_KHR) {
        if (acq == VK_TIMEOUT) {
            g_swapchain_dirty = true;
        }
        return false;
    }
    g_has_acquired = true;

    std::lock_guard<std::mutex> lock(g_queue_mutex);

    // 1. Submit any command buffers the core recorded for this frame
    if (!g_core_cmds.empty()) {
        VkSubmitInfo coreSub = {};
        coreSub.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        coreSub.commandBufferCount = static_cast<uint32_t>(g_core_cmds.size());
        coreSub.pCommandBuffers = g_core_cmds.data();
        if (g_core_signal_sem != VK_NULL_HANDLE) {
            coreSub.signalSemaphoreCount = 1;
            coreSub.pSignalSemaphores = &g_core_signal_sem;
        }
        VkResult coreRes = g_vkQueueSubmit(g_queue, 1, &coreSub, VK_NULL_HANDLE);
        if (coreRes != VK_SUCCESS) {
            VK_LOGE("Core vkQueueSubmit failed: %d", static_cast<int>(coreRes));
        }
        g_core_cmds.clear();
    }

    // 2. Record presentation command buffer (zero-copy blit OR color-correction shader pass)
    VkCommandBuffer cmd = g_present_cmds[slot];
    g_vkResetCommandBuffer(cmd, 0);
    VkCommandBufferBeginInfo bi = {};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    g_vkBeginCommandBuffer(cmd, &bi);

    VkImage dstImg = g_swap_images[g_swap_image_index];
    VkImage srcImg = g_core_image.create_info.image;

    const float sw = static_cast<float>(g_swap_extent.width);
    const float sh = static_cast<float>(g_swap_extent.height);
    const float targetAspect = (aspectMode == 1) ? (4.0f / 3.0f)
                             : (aspectMode == 2) ? (sw / std::max(sh, 1.0f))
                             : (coreAspect > 1.5f ? coreAspect : (16.0f / 9.0f));
    const float screenAspect = sw / std::max(sh, 1.0f);
    float sx = 1.0f, sy = 1.0f;
    if (screenAspect > targetAspect) sx = targetAspect / screenAspect;
    else sy = screenAspect / targetAspect;

    bool usedColorPass = false;
#ifdef HAVE_VK_COLOR_SHADERS
    if (!color.isNeutral() && g_color_pipeline_ready && g_core_image.image_view != VK_NULL_HANDLE) {
        VkDescriptorImageInfo di = {};
        di.sampler = linearFilter ? g_sampler_linear : g_sampler_nearest;
        di.imageView = g_core_image.image_view;
        di.imageLayout = (g_core_image.image_layout == VK_IMAGE_LAYOUT_GENERAL)
            ? VK_IMAGE_LAYOUT_GENERAL
            : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

        VkWriteDescriptorSet wd = {};
        wd.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        wd.dstSet = g_desc_sets[slot];
        wd.dstBinding = 0;
        wd.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        wd.descriptorCount = 1;
        wd.pImageInfo = &di;
        g_vkUpdateDescriptorSets(g_device, 1, &wd, 0, nullptr);

        VkClearValue clear = {};
        clear.color = {{0.0f, 0.0f, 0.0f, 1.0f}};
        VkRenderPassBeginInfo rbi = {};
        rbi.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
        rbi.renderPass = g_render_pass;
        rbi.framebuffer = g_swap_fbs[g_swap_image_index];
        rbi.renderArea.extent = g_swap_extent;
        rbi.clearValueCount = 1;
        rbi.pClearValues = &clear;
        g_vkCmdBeginRenderPass(cmd, &rbi, VK_SUBPASS_CONTENTS_INLINE);

        VkViewport vp = {0.0f, 0.0f, sw, sh, 0.0f, 1.0f};
        VkRect2D sc = {{0, 0}, g_swap_extent};
        g_vkCmdSetViewport(cmd, 0, 1, &vp);
        g_vkCmdSetScissor(cmd, 0, 1, &sc);
        g_vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, g_pipeline);
        g_vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, g_pipeline_layout,
                                  0, 1, &g_desc_sets[slot], 0, nullptr);

        ColorPushConstants pc = {};
        pc.params0[0] = color.brightness;
        pc.params0[1] = color.contrast;
        pc.params0[2] = color.gamma;
        pc.params0[3] = color.saturation;
        pc.params1[0] = color.expandTvRange ? 1.0f : 0.0f;
        pc.params1[1] = color.swapRedBlue ? 1.0f : 0.0f;
        pc.params1[2] = 1.0f;
        pc.params1[3] = 1.0f;
        pc.rect[0] = sx;
        pc.rect[1] = sy;
        pc.rect[2] = bottomLeftOrigin ? 1.0f : 0.0f;
        g_vkCmdPushConstants(cmd, g_pipeline_layout,
                             VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
                             0, sizeof(pc), &pc);
        g_vkCmdDraw(cmd, 4, 1, 0, 0);
        g_vkCmdEndRenderPass(cmd);
        usedColorPass = true;
    }
#endif

    if (!usedColorPass) {
        if (!g_swap_supports_transfer_dst) {
            g_vkEndCommandBuffer(cmd);
            VK_LOGE("Swapchain lacks TRANSFER_DST and color shader pipeline unavailable; skipping blit frame");
            g_swapchain_dirty = true;
            return false;
        }
        cmd_image_barrier(cmd, dstImg,
                          VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                          0, VK_ACCESS_TRANSFER_WRITE_BIT,
                          VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);

        VkClearColorValue black = {{0.0f, 0.0f, 0.0f, 1.0f}};
        VkImageSubresourceRange range = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        g_vkCmdClearColorImage(cmd, dstImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &range);

        const bool needQfTransfer =
            g_core_src_queue_family != VK_QUEUE_FAMILY_IGNORED &&
            g_core_src_queue_family != g_queue_family;
        cmd_image_barrier_qf(cmd, srcImg,
                             g_core_image.image_layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                             VK_ACCESS_MEMORY_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                             VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                             needQfTransfer ? g_core_src_queue_family : VK_QUEUE_FAMILY_IGNORED,
                             needQfTransfer ? g_queue_family : VK_QUEUE_FAMILY_IGNORED);

        const int32_t dstW = std::max(1, static_cast<int32_t>(std::lround(sw * sx)));
        const int32_t dstH = std::max(1, static_cast<int32_t>(std::lround(sh * sy)));
        const int32_t offX = std::max(0, (static_cast<int32_t>(g_swap_extent.width) - dstW) / 2);
        const int32_t offY = std::max(0, (static_cast<int32_t>(g_swap_extent.height) - dstH) / 2);

        VkImageBlit blit = {};
        blit.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        blit.srcOffsets[0] = {0, bottomLeftOrigin ? static_cast<int32_t>(frameHeight) : 0, 0};
        blit.srcOffsets[1] = {static_cast<int32_t>(frameWidth), bottomLeftOrigin ? 0 : static_cast<int32_t>(frameHeight), 1};
        blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        blit.dstOffsets[0] = {offX, offY, 0};
        blit.dstOffsets[1] = {offX + dstW, offY + dstH, 1};

        g_vkCmdBlitImage(cmd, srcImg, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                         dstImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                         1, &blit, linearFilter ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);

        cmd_image_barrier_qf(cmd, srcImg,
                             VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, g_core_image.image_layout,
                             VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_SHADER_READ_BIT,
                             VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                             needQfTransfer ? g_queue_family : VK_QUEUE_FAMILY_IGNORED,
                             needQfTransfer ? g_core_src_queue_family : VK_QUEUE_FAMILY_IGNORED);
        cmd_image_barrier(cmd, dstImg,
                          VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                          VK_ACCESS_TRANSFER_WRITE_BIT, 0,
                          VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
    }

    g_vkEndCommandBuffer(cmd);

    std::vector<VkSemaphore> waitSems;
    std::vector<VkPipelineStageFlags> waitStages;
    waitSems.push_back(g_acquire_sems[slot]);
    waitStages.push_back(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT);
    for (VkSemaphore s : g_core_wait_sems) {
        if (s != VK_NULL_HANDLE) {
            waitSems.push_back(s);
            waitStages.push_back(VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT);
        }
    }

    g_vkResetFences(g_device, 1, &g_in_flight_fences[slot]);

    VkSubmitInfo si = {};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.waitSemaphoreCount = static_cast<uint32_t>(waitSems.size());
    si.pWaitSemaphores = waitSems.data();
    si.pWaitDstStageMask = waitStages.data();
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmd;
    si.signalSemaphoreCount = 1;
    si.pSignalSemaphores = &g_present_sems[slot];
    VkResult subRes = g_vkQueueSubmit(g_queue, 1, &si, g_in_flight_fences[slot]);
    if (subRes != VK_SUCCESS) {
        VK_LOGE("Present vkQueueSubmit failed (%d); recreating fence for slot %u to avoid deadlock",
                static_cast<int>(subRes), slot);
        if (g_vkDestroyFence && g_vkCreateFence) {
            g_vkDestroyFence(g_device, g_in_flight_fences[slot], nullptr);
            VkFenceCreateInfo fi = {};
            fi.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
            fi.flags = VK_FENCE_CREATE_SIGNALED_BIT;
            if (g_vkCreateFence(g_device, &fi, nullptr, &g_in_flight_fences[slot]) != VK_SUCCESS) {
                g_in_flight_fences[slot] = VK_NULL_HANDLE;
            }
        }
        g_swapchain_dirty = true;
        return false;
    }

    VkPresentInfoKHR pi = {};
    pi.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
    pi.waitSemaphoreCount = 1;
    pi.pWaitSemaphores = &g_present_sems[slot];
    pi.swapchainCount = 1;
    pi.pSwapchains = &g_swapchain;
    pi.pImageIndices = &g_swap_image_index;
    VkResult pres = g_vkQueuePresentKHR(g_queue, &pi);
    if (pres == VK_ERROR_OUT_OF_DATE_KHR || pres == VK_SUBOPTIMAL_KHR) {
        g_swapchain_dirty = true;
    }

    g_sync_index = (g_sync_index + 1u) % g_num_sync_images;
    return true;
}

std::string get_device_name() {
    return g_gpu_name;
}

} // namespace retrovk
