# Interim a75 fixtures (02.20.60 stand-ins until the 02.20.04 capture)

These files are interim stand-ins for a Q Revo (`roborock.vacuum.a75`). They come from
python-roborock commit `d2cda89`, where the a75 home data reports firmware 02.20.60. No file
comes from our own robot yet. The real capture of that robot on firmware 02.20.04 replaces
them file for file.

The files are copied unchanged from local_roborock_server commit `c1f1abb`,
`tests/fixtures/a75/interim_02.20.60/`. That commit's `tools/a75_capture` wrote them in its
capture format, and every file went through `python -m tools.a75_capture.anonymize`. Each file
holds one RPC as `{"method": ..., "response": {"result": ...}}`, except the two home data files.

`generateTestFixtures` in `composeApp/build.gradle.kts` reads every `*.json` file in this folder
into `Fixtures.A75`, keyed by the file name without `.json`.

Labels:

- **verbatim**: copied from python-roborock `d2cda89`, then anonymized.
- **a75 values**: an a75 shape or value from `d2cda89`, placed in a shape from another source.
- **synthesized**: written by hand in the shape python-roborock or the app parses. No a75 ever sent it.

| File | Label | Source |
|---|---|---|
| `home_data_device_q_revo.json` | verbatim | `tests/testdata/home_data_device_q_revo.json` (firmware 02.20.60) |
| `home_data_product_a75.json` | verbatim | `tests/testdata/home_data_product_a75.json` |
| `get_room_mapping.json` | verbatim | `tests/protocols/testdata/v1_protocol/get_room_mapping.json` |
| `get_multi_maps_list.json` | verbatim | `tests/protocols/testdata/v1_protocol/get_multi_maps_list.json` |
| `get_dnd_timer.json` | verbatim | `tests/protocols/testdata/v1_protocol/get_dnd.json` |
| `get_sound_volume.json` | verbatim | `tests/protocols/testdata/v1_protocol/get_volume.json` |
| `get_status.json` | a75 values | `deviceStatus` of the a75 home data (state, battery, fan power, water box mode, error, charge and dry status) in the `tests/mock_data.py` STATUS shape (an S7 MaxV Ultra). `dock_type` 8 (python-roborock names it `pearl_dock` in `d2cda89` and `p10_dock` in 4.20.0). The camera fields are removed. |
| `app_get_init_status.json` | a75 values | `featureSet` and `newFeatureSet` of the a75 home data. `local_info` comes from `tests/mock_data.py`. `feature_info` is empty because no a75 source lists it. |
| `get_consumable.json` | synthesized | `tests/mock_data.py` CONSUMABLE |
| `get_clean_summary.json` | synthesized | `tests/mock_data.py` CLEAN_SUMMARY |
| `get_network_info.json` | synthesized | `tests/mock_data.py` NETWORK_INFO, which the anonymizer rewrote |
| `get_carpet_mode.json`, `get_collision_avoid_status.json`, `app_get_carpet_deep_clean_status.json`, `get_wash_towel_mode.json`, `get_smart_wash_params.json` | synthesized | answers a P20 (a184) gave, as listed in `COMMANDS.md` of `mark-schultz-wu/roborock-p20-offline` |
| `app_get_dryer_setting.json` | synthesized | the body LocalRock's `DryerSettingBodyTest` parses |
| `get_timer.json` | synthesized | one schedule in the shape `tests/test_timer_rpc.py` expects |
| `get_customize_clean_mode.json` | synthesized | one row per segment in `get_room_mapping.json` |
| `get_child_lock_status.json`, `get_valley_electricity_timer.json`, `get_dust_collection_mode.json`, `get_handle_leak_water_status.json` | synthesized | defaults in the shape of the python-roborock container |
| `get_map_v1.json` | synthesized | a 64 × 48 V1 (`rr`) map: rooms 16, 17 and 18 with doors, and the robot on its dock. `MapParser` renders it. |

The `d2cda89` testdata has no a75 map. Its `raw-mqtt-map301` sample is a protobuf map
from another model.

## Before you build on these

- Only the verbatim rows, the home data `deviceStatus` and the feature bits come from an a75.
  Every other value is a plausible stand-in. Never assert an a75 behaviour from one.
- `A75FeatureFlagsTest` asserts only the feature bits. Rerun it when the 02.20.04 capture lands,
  because firmware 02.20.04 can report different bits.
- The capture leaves out `app_get_clean_estimate_info`. No source gives its answer shape, and
  Home Assistant reads `clean_percent` from `get_status` instead.
- The server answers `get_timer` itself and merges the cloud schedules into the answer. A
  capture through the server records that merged answer, not the robot's.
- `get_dust_collection_mode` and `get_handle_leak_water_status` may be unsupported on an a75.
  A real capture records an error answer for them.
