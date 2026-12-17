cmake_minimum_required(VERSION 3.25)
project(DariushOpenVPN3Core LANGUAGES C CXX)

if(NOT DEFINED OPENVPN3_SOURCE_DIR)
    message(FATAL_ERROR "Set OPENVPN3_SOURCE_DIR to the pinned OpenVPN 3 source checkout")
endif()

if(NOT EXISTS "${OPENVPN3_SOURCE_DIR}/cmake/findcoredeps.cmake")
    message(FATAL_ERROR "OPENVPN3_SOURCE_DIR does not contain the expected OpenVPN 3 CMake helpers")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Reuse OpenVPN 3's own dependency wiring and compile definitions. Its helper
# deliberately compiles data_epoch.cpp in the same target as ovpncli.cpp.
list(PREPEND CMAKE_MODULE_PATH "${OPENVPN3_SOURCE_DIR}/cmake")
include(findcoredeps)

add_library(dariush_openvpn3_core SHARED
    "${OPENVPN3_SOURCE_DIR}/client/ovpncli.cpp"
    # JNI entry points: profile parsing/version smoke API; VPN tunnel lifecycle follows separately.
    "${CMAKE_CURRENT_LIST_DIR}/jni_bridge.cpp"
)

add_core_dependencies(dariush_openvpn3_core)

# OpenVPN 3's generic UNIX helper links pthread explicitly. Android's NDK
# provides pthread symbols through libc and has no separate libpthread.so.
if(ANDROID)
    get_target_property(_dariush_core_link_libs dariush_openvpn3_core LINK_LIBRARIES)
    if(_dariush_core_link_libs)
        list(REMOVE_ITEM _dariush_core_link_libs pthread)
        set_property(TARGET dariush_openvpn3_core PROPERTY LINK_LIBRARIES "${_dariush_core_link_libs}")
    endif()
endif()

target_compile_definitions(dariush_openvpn3_core PRIVATE
    OPENVPN_PLATFORM_ANDROID
)

set_target_properties(dariush_openvpn3_core PROPERTIES
    OUTPUT_NAME "dariush_openvpn3_core"
    CXX_VISIBILITY_PRESET default
    VISIBILITY_INLINES_HIDDEN OFF
)
