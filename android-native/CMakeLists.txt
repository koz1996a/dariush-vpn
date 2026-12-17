cmake_minimum_required(VERSION 3.25)
project(DariushOpenVPN3Core LANGUAGES C CXX)

if(NOT DEFINED OPENVPN3_SOURCE_DIR)
    message(FATAL_ERROR "Set OPENVPN3_SOURCE_DIR to the pinned OpenVPN 3 source checkout")
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

list(PREPEND CMAKE_MODULE_PATH "${OPENVPN3_SOURCE_DIR}/cmake")

# Use OpenVPN 3's patched Asio overlay and the Android-built vcpkg packages.
find_package(asio REQUIRED)
find_package(lz4 REQUIRED)
find_package(fmt CONFIG REQUIRED)
find_package(OpenSSL REQUIRED)

add_library(dariush_openvpn3_core SHARED
    "${OPENVPN3_SOURCE_DIR}/client/ovpncli.cpp"
    "${OPENVPN3_SOURCE_DIR}/openvpn/crypto/data_epoch.cpp"
)

target_include_directories(dariush_openvpn3_core PRIVATE "${OPENVPN3_SOURCE_DIR}")
target_compile_definitions(dariush_openvpn3_core PRIVATE
    ASIO_STANDALONE
    USE_ASIO
    HAVE_LZ4
    USE_OPENSSL
    OPENVPN_PLATFORM_ANDROID
)

target_link_libraries(dariush_openvpn3_core PRIVATE
    asio::asio
    lz4::lz4
    fmt::fmt
    OpenSSL::SSL
    OpenSSL::Crypto
)

set_target_properties(dariush_openvpn3_core PROPERTIES
    OUTPUT_NAME "dariush_openvpn3_core"
    CXX_VISIBILITY_PRESET default
    VISIBILITY_INLINES_HIDDEN OFF
)
