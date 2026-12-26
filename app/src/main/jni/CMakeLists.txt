cmake_minimum_required(VERSION 3.18)
project(direct_input C)

# Root helper: exclusively grabs physical keyboards/mice (EVIOCGRAB) and
# replays them through a clean uinput virtual keyboard/mouse. Packaged as
# lib*.so so Android extracts it with execute permission.
add_executable(inputdirect input_direct.c)
set_target_properties(inputdirect PROPERTIES
    PREFIX "lib"
    OUTPUT_NAME "inputdirect"
    SUFFIX ".so"
    C_STANDARD 11
    C_STANDARD_REQUIRED ON)
target_compile_options(inputdirect PRIVATE -Wall -Wextra -O2)
target_link_libraries(inputdirect log)
