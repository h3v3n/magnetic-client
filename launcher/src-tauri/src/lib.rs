mod accounts;
mod bridge;
mod config;
mod cosmetics;
mod installer;
mod instances;
mod modrinth;
mod panorama;
mod runner;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    if let Err(err) = config::ensure_launcher_structure() {
        eprintln!("Warning: could not initialize ~/.magnetic-client: {}", err);
    }
    if let Err(err) = modrinth::ensure_default_profile_client_synced() {
        eprintln!("Warning: could not sync embedded magnetic-reworked.jar: {}", err);
    }

    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            bridge::start_bridge_watcher(app.handle().clone());
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            // Bridge
            bridge::get_bridge_state,
            bridge::save_bridge_theme,
            // Config & Profiles & Social
            config::get_config,
            config::save_config,
            config::detect_java_installations,
            config::get_profiles,
            config::create_profile,
            config::delete_profile,
            config::set_active_profile,
            config::open_profile_folder,
            config::update_profile_settings,
            config::get_system_memory,
            config::browse_java_binary,
            config::get_social_entries,
            config::get_social_data,
            config::add_social_entry,
            config::remove_social_entry,
            config::send_social_message,
            // Modrinth & Mods management
            instances::list_instances,
            instances::create_instance,
            instances::delete_instance,
            instances::update_instance_meta,
            instances::duplicate_instance,
            instances::export_instance_snapshot,
            instances::open_exports_folder,
            instances::toggle_mod_jar,
            instances::open_mods_folder,
            instances::install_modpack,
            modrinth::search_modrinth,
            modrinth::install_modrinth_project,
            modrinth::sync_default_optimization_mods,
            modrinth::get_installed_mods,
            modrinth::toggle_mod,
            modrinth::delete_installed_mod,
            modrinth::save_profile_snapshot,
            // Accounts & Skins
            accounts::get_accounts,
            accounts::add_offline_account,
            accounts::start_microsoft_login,
            accounts::poll_microsoft_login,
            accounts::set_active_account,
            accounts::remove_account,
            accounts::fetch_player_skin,
            accounts::fetch_skin_data_url,
            // Cosmetics & Cosmetica API
            cosmetics::get_cosmetics,
            cosmetics::save_cosmetics,
            cosmetics::get_cosmetic_presets,
            cosmetics::save_cosmetic_preset,
            cosmetics::delete_cosmetic_preset,
            cosmetics::list_custom_capes,
            cosmetics::import_custom_cape,
            cosmetics::cosmetica_get_catalog,
            cosmetics::cosmetica_search,
            cosmetics::cosmetica_lookup_user,
            cosmetics::cosmetica_get_item_assets,
            // Panorama
            panorama::get_panorama_faces,
            // Game runner
            runner::launch_game,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Magnetic Launcher");
}
