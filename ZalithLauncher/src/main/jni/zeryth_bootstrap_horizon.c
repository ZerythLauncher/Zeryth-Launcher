/* Horizon NativeActivity bootstrap: see zeryth_bootstrap_common.h. */
#define ZERYTH_ENGINE "horizon"
#define ZERYTH_ENTRY_LIBRARY "libhorizon.so"
#define ZERYTH_ENTRY_SYMBOL "ANativeActivity_onCreate"
#define ZERYTH_BOOTSTRAP_NAME zeryth_bootstrap_horizon_on_create
#include "zeryth_bootstrap_common.h"
