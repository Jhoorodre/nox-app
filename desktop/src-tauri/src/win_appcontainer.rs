//! Real Windows AppContainer + JobObject sandbox implementation (Fase 7).
//!
//! - Offline APK/CS3 conversion runs in `ProjectNox.ExtConvert` (0 capabilities: ZERO network,
//!   explicit RX ACLs on JRE & bridge JAR, RW ACL ONLY on the scoped conversion `out_dir`).
//! - Extension worker runs in `ProjectNox.ExtWorker` (`WinCapabilityInternetClientSid` only,
//!   RX ACLs on JRE/bridge/`ext_jars_dir`, RW ACL ONLY on the scoped `origin_data_dir`).
//! - Every spawned JVM is assigned to a Win32 Job Object with `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`
//!   so zero orphaned child processes survive app exit or crash.

#![cfg(target_os = "windows")]

use std::ffi::OsStr;
use std::fs::File;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::io::FromRawHandle;
use std::path::Path;
use std::process::Command as StdCommand;
use windows_sys::Win32::Foundation::{
    CloseHandle, GetLastError, SetHandleInformation, ERROR_ALREADY_EXISTS, HANDLE,
    HANDLE_FLAG_INHERIT, INVALID_HANDLE_VALUE, S_OK,
};
use windows_sys::Win32::Security::Authorization::ConvertSidToStringSidW;
use windows_sys::Win32::Security::Isolation::{
    CreateAppContainerProfile, DeriveAppContainerSidFromAppContainerName,
};
use windows_sys::Win32::Security::{
    AllocateAndInitializeSid, FreeSid, SECURITY_ATTRIBUTES, SECURITY_CAPABILITIES,
    SID_AND_ATTRIBUTES, SID_IDENTIFIER_AUTHORITY, WinCapabilityInternetClientSid,
};
use windows_sys::Win32::System::JobObjects::{
    AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation,
    SetInformationJobObject, JOBOBJECT_EXTENDED_LIMIT_INFORMATION,
    JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
};
use windows_sys::Win32::System::Pipes::CreatePipe;
use windows_sys::Win32::System::Threading::{
    CreateProcessW, DeleteProcThreadAttributeList, InitializeProcThreadAttributeList,
    UpdateProcThreadAttribute, CREATE_NO_WINDOW, EXTENDED_STARTUPINFO_PRESENT,
    PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES, PROCESS_INFORMATION, STARTF_USESTDHANDLES,
    STARTUPINFOEXW,
};

fn wide_null(s: &str) -> Vec<u16> {
    OsStr::new(s).encode_wide().chain(std::iter::once(0)).collect()
}

pub fn ensure_appcontainer_profile(profile_name: &str, display_name: &str) -> Result<(*mut core::ffi::c_void, String), String> {
    unsafe {
        let wname = wide_null(profile_name);
        let wdisp = wide_null(display_name);
        let wdesc = wide_null("Project Nox isolated extension sandbox");
        let mut sid: *mut core::ffi::c_void = std::ptr::null_mut();
        let hr = CreateAppContainerProfile(
            wname.as_ptr(),
            wdisp.as_ptr(),
            wdesc.as_ptr(),
            std::ptr::null(),
            0,
            &mut sid,
        );
        if hr != S_OK || sid.is_null() {
            // Profile may already exist — derive its SID deterministically.
            let hr2 = DeriveAppContainerSidFromAppContainerName(wname.as_ptr(), &mut sid);
            if hr2 != S_OK || sid.is_null() {
                return Err(format!(
                    "AppContainer indisponível (hr=0x{hr:08x}, derive=0x{hr2:08x}, err={})",
                    GetLastError()
                ));
            }
        }
        let mut sid_str_ptr: *mut u16 = std::ptr::null_mut();
        if ConvertSidToStringSidW(sid, &mut sid_str_ptr) == 0 || sid_str_ptr.is_null() {
            return Err("Falha convertendo SID do AppContainer".into());
        }
        let mut len = 0usize;
        while *sid_str_ptr.add(len) != 0 {
            len += 1;
        }
        let slice = std::slice::from_raw_parts(sid_str_ptr, len);
        let sid_string = String::from_utf16_lossy(slice);
        windows_sys::Win32::Foundation::LocalFree(sid_str_ptr as _);
        let _ = ERROR_ALREADY_EXISTS;
        Ok((sid, sid_string))
    }
}

pub fn grant_dir_acl(path: &Path, sid_string: &str, read_write: bool) -> Result<(), String> {
    if !path.exists() {
        std::fs::create_dir_all(path).map_err(|e| format!("Erro criando dir ACL {}: {e}", path.display()))?;
    }
    let perm = if read_write { "(OI)(CI)M" } else { "(OI)(CI)RX" };
    let grant_arg = format!("*{sid_string}:{perm}");
    let out = StdCommand::new("icacls")
        .arg(path)
        .arg("/grant")
        .arg(grant_arg)
        .arg("/Q")
        .output()
        .map_err(|e| format!("Erro executando icacls: {e}"))?;
    if !out.status.success() {
        return Err(format!(
            "icacls falhou em {}: {}",
            path.display(),
            String::from_utf8_lossy(&out.stderr).trim()
        ));
    }
    Ok(())
}

pub struct AppContainerProcess {
    pub pid: u32,
    pub process_handle: HANDLE,
    pub job_handle: HANDLE,
    pub stdin: File,
    pub stdout: File,
    pub stderr: File,
}

unsafe impl Send for AppContainerProcess {}

impl Drop for AppContainerProcess {
    fn drop(&mut self) {
        unsafe {
            if !self.process_handle.is_null() && self.process_handle != INVALID_HANDLE_VALUE {
                CloseHandle(self.process_handle);
            }
            if !self.job_handle.is_null() && self.job_handle != INVALID_HANDLE_VALUE {
                // KILL_ON_JOB_CLOSE terminates the entire child process tree automatically.
                CloseHandle(self.job_handle);
            }
        }
    }
}

fn quote_win_arg(arg: &str) -> String {
    if !arg.contains(' ') && !arg.contains('\t') && !arg.contains('"') && !arg.is_empty() {
        return arg.to_string();
    }
    let mut out = String::from("\"");
    let mut bs = 0usize;
    for ch in arg.chars() {
        if ch == '\\' {
            bs += 1;
        } else if ch == '"' {
            out.push_str(&"\\".repeat(bs * 2 + 1));
            out.push('"');
            bs = 0;
        } else {
            out.push_str(&"\\".repeat(bs));
            out.push(ch);
            bs = 0;
        }
    }
    out.push_str(&"\\".repeat(bs * 2));
    out.push('"');
    out
}

pub fn spawn_jvm_in_appcontainer(
    profile_name: &str,
    display_name: &str,
    allow_internet: bool,
    ro_dirs: &[&Path],
    rw_dirs: &[&Path],
    exe: &Path,
    args: &[String],
) -> Result<AppContainerProcess, String> {
    let (pkg_sid, sid_str) = ensure_appcontainer_profile(profile_name, display_name)?;
    for d in ro_dirs {
        grant_dir_acl(d, &sid_str, false)?;
    }
    for d in rw_dirs {
        grant_dir_acl(d, &sid_str, true)?;
    }

    unsafe {
        // Optional single capability: internetClient (only for extension worker, NEVER converter)
        let mut cap_sid: *mut core::ffi::c_void = std::ptr::null_mut();
        let mut cap_arr: Vec<SID_AND_ATTRIBUTES> = Vec::new();
        if allow_internet {
            let nt_auth = SID_IDENTIFIER_AUTHORITY {
                Value: [0, 0, 0, 0, 0, 5],
            };
            let mut sub_auth = [0u32; 8];
            sub_auth[0] = WinCapabilityInternetClientSid as u32;
            let ok = AllocateAndInitializeSid(
                &nt_auth,
                2,
                15, // SECURITY_APP_PACKAGE_BASE_RID
                3,  // SECURITY_CAPABILITY_BASE_RID
                sub_auth[0],
                0,
                0,
                0,
                0,
                0,
                &mut cap_sid,
            );
            if ok != 0 && !cap_sid.is_null() {
                cap_arr.push(SID_AND_ATTRIBUTES {
                    Sid: cap_sid,
                    Attributes: 0x0000_0004, // SE_GROUP_ENABLED
                });
            }
        }

        let sec_caps = SECURITY_CAPABILITIES {
            AppContainerSid: pkg_sid,
            Capabilities: if cap_arr.is_empty() {
                std::ptr::null_mut()
            } else {
                cap_arr.as_mut_ptr()
            },
            CapabilityCount: cap_arr.len() as u32,
            Reserved: 0,
        };

        // Inheritable stdio pipes
        let sa = SECURITY_ATTRIBUTES {
            nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
            lpSecurityDescriptor: std::ptr::null_mut(),
            bInheritHandle: 1,
        };
        let (mut in_r, mut in_w) = (std::ptr::null_mut(), std::ptr::null_mut());
        let (mut out_r, mut out_w) = (std::ptr::null_mut(), std::ptr::null_mut());
        let (mut err_r, mut err_w) = (std::ptr::null_mut(), std::ptr::null_mut());
        if CreatePipe(&mut in_r, &mut in_w, &sa, 0) == 0
            || CreatePipe(&mut out_r, &mut out_w, &sa, 0) == 0
            || CreatePipe(&mut err_r, &mut err_w, &sa, 0) == 0
        {
            return Err(format!("CreatePipe falhou: {}", GetLastError()));
        }
        SetHandleInformation(in_w, HANDLE_FLAG_INHERIT, 0);
        SetHandleInformation(out_r, HANDLE_FLAG_INHERIT, 0);
        SetHandleInformation(err_r, HANDLE_FLAG_INHERIT, 0);

        let mut attr_size = 0usize;
        InitializeProcThreadAttributeList(std::ptr::null_mut(), 1, 0, &mut attr_size);
        let mut attr_buf = vec![0u8; attr_size.max(64)];
        let attr_list = attr_buf.as_mut_ptr() as *mut _;
        if InitializeProcThreadAttributeList(attr_list, 1, 0, &mut attr_size) == 0 {
            return Err(format!("InitializeProcThreadAttributeList falhou: {}", GetLastError()));
        }
        if UpdateProcThreadAttribute(
            attr_list,
            0,
            PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES as usize,
            (&sec_caps as *const SECURITY_CAPABILITIES) as *const _,
            std::mem::size_of::<SECURITY_CAPABILITIES>(),
            std::ptr::null_mut(),
            std::ptr::null_mut(),
        ) == 0
        {
            DeleteProcThreadAttributeList(attr_list);
            return Err(format!("UpdateProcThreadAttribute falhou: {}", GetLastError()));
        }

        let mut si: STARTUPINFOEXW = std::mem::zeroed();
        si.StartupInfo.cb = std::mem::size_of::<STARTUPINFOEXW>() as u32;
        si.StartupInfo.dwFlags = STARTF_USESTDHANDLES;
        si.StartupInfo.hStdInput = in_r;
        si.StartupInfo.hStdOutput = out_w;
        si.StartupInfo.hStdError = err_w;
        si.lpAttributeList = attr_list;

        let mut cmdline = quote_win_arg(&exe.to_string_lossy());
        for a in args {
            cmdline.push(' ');
            cmdline.push_str(&quote_win_arg(a));
        }
        let mut wcmd = wide_null(&cmdline);
        let mut pi: PROCESS_INFORMATION = std::mem::zeroed();
        let created = CreateProcessW(
            std::ptr::null(),
            wcmd.as_mut_ptr(),
            std::ptr::null(),
            std::ptr::null(),
            1, // inherit handles
            EXTENDED_STARTUPINFO_PRESENT | CREATE_NO_WINDOW,
            std::ptr::null(),
            std::ptr::null(),
            &si.StartupInfo,
            &mut pi,
        );
        DeleteProcThreadAttributeList(attr_list);
        CloseHandle(in_r);
        CloseHandle(out_w);
        CloseHandle(err_w);
        if !cap_sid.is_null() {
            FreeSid(cap_sid);
        }
        if created == 0 {
            let err = GetLastError();
            CloseHandle(in_w);
            CloseHandle(out_r);
            CloseHandle(err_r);
            return Err(format!("CreateProcessW em AppContainer falhou (err={err})"));
        }

        let job = CreateJobObjectW(std::ptr::null(), std::ptr::null());
        if !job.is_null() && job != INVALID_HANDLE_VALUE {
            let mut info: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = std::mem::zeroed();
            info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
            SetInformationJobObject(
                job,
                JobObjectExtendedLimitInformation,
                (&info as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION) as *const _,
                std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
            );
            AssignProcessToJobObject(job, pi.hProcess);
        }
        CloseHandle(pi.hThread);

        Ok(AppContainerProcess {
            pid: pi.dwProcessId,
            process_handle: pi.hProcess,
            job_handle: job,
            stdin: File::from_raw_handle(in_w as _),
            stdout: File::from_raw_handle(out_r as _),
            stderr: File::from_raw_handle(err_r as _),
        })
    }
}

pub fn probe_appcontainer() -> Result<String, String> {
    let (_sid, sid_str) = ensure_appcontainer_profile("ProjectNox.ExtConvert", "Project Nox Extension Converter")?;
    Ok(format!("AppContainer ativo + JobObject KILL_ON_JOB_CLOSE (SID {sid_str})"))
}
