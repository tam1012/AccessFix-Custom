# Bien dich thu vien chuyen luu luong hev-socks5-tunnel (giay phep MIT) kem ung dung.
# Cac thu vien phu (yaml, lwip, hev-task-system) lay tu thu muc mau cua chinh no.
TOP_PATH := $(call my-dir)
HEV_PATH := $(TOP_PATH)/../cpp/hev-socks5-tunnel

rwildcard=$(foreach d,$(wildcard $1*), \
          $(call rwildcard,$d/,$2) \
          $(filter $(subst *,%,$2),$d))

include $(HEV_PATH)/third-part/yaml/Android.mk
ENABLE_MEMALLOC_SLICE := 0
include $(HEV_PATH)/third-part/hev-task-system/Android.mk
include $(HEV_PATH)/third-part/lwip/Android.mk

LOCAL_PATH := $(TOP_PATH)
HEV_SRC := $(call rwildcard,$(HEV_PATH)/src/,*.c *.S)
HEV_INC := \
    $(HEV_PATH)/src \
    $(HEV_PATH)/src/misc \
    $(HEV_PATH)/src/core/include \
    $(HEV_PATH)/third-part/yaml/include \
    $(HEV_PATH)/third-part/lwip/src/include \
    $(HEV_PATH)/third-part/lwip/src/ports/include \
    $(HEV_PATH)/third-part/hev-task-system/include

include $(CLEAR_VARS)
LOCAL_MODULE := hev-socks5-tunnel
LOCAL_SRC_FILES := $(HEV_SRC:$(LOCAL_PATH)/%=%)
LOCAL_C_INCLUDES := $(HEV_INC)
LOCAL_CFLAGS += -DFD_SET_DEFINED -DSOCKLEN_T_DEFINED -DENABLE_LIBRARY
LOCAL_CFLAGS += -fno-stack-clash-protection -DCOMMIT_ID=\"accessfix\"
LOCAL_STATIC_LIBRARIES := yaml lwip hev-task-system
# Android 15+ yeu cau thu vien can theo trang 16KB
LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
include $(BUILD_SHARED_LIBRARY)
