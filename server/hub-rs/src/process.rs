//! Hub 进程生命周期。信号处理器只置位；等待、日志和锁都放在正常线程上。
//! 只对自己创建、尚未回收的组长发组信号，绝不使用从磁盘恢复的裸 PID。
use std::io;
use std::os::unix::process::CommandExt;
use std::process::{Child, Command};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

static STOP: AtomicBool = AtomicBool::new(false);

extern "C" fn request_stop(_: libc::c_int) {
    STOP.store(true, Ordering::Release);
}

pub fn install() -> io::Result<()> {
    // 必须在创建 Tokio 工作线程之前安装；父进程退出与注册之间也可能有竞争。
    unsafe {
        let parent = libc::getppid();
        for sig in [libc::SIGINT, libc::SIGTERM] {
            if libc::signal(sig, request_stop as *const () as libc::sighandler_t) == libc::SIG_ERR {
                return Err(io::Error::last_os_error());
            }
        }
        #[cfg(any(target_os = "linux", target_os = "android"))]
        {
            if libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGTERM as libc::c_ulong, 0 as libc::c_ulong, 0 as libc::c_ulong, 0 as libc::c_ulong) != 0 {
                return Err(io::Error::last_os_error());
            }
            if libc::getppid() != parent {
                request_stop(libc::SIGTERM);
            }
        }
    }
    Ok(())
}

pub fn stopping() -> bool {
    STOP.load(Ordering::Acquire)
}

pub async fn shutdown_signal() {
    while !stopping() {
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
}

pub fn spawn_group(cmd: &mut Command) -> io::Result<Child> {
    if stopping() {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "服务正在退出"));
    }
    cmd.process_group(0).spawn()
}

pub fn terminate(mut child: Child) -> io::Result<()> {
    let pgid = libc::pid_t::try_from(child.id()).map_err(|_| io::ErrorKind::InvalidInput)?;
    if pgid <= 1 || pgid == unsafe { libc::getpgrp() } {
        return Err(io::ErrorKind::InvalidInput.into());
    }
    // 在最后一次组信号前不 wait，避免组长 PID 被复用；即使组长先退出也清掉后代。
    unsafe { libc::killpg(pgid, libc::SIGTERM); }
    std::thread::sleep(Duration::from_millis(300));
    if unsafe { libc::killpg(pgid, libc::SIGKILL) } != 0 {
        let error = io::Error::last_os_error();
        if error.raw_os_error() != Some(libc::ESRCH) {
            let _ = child.kill();
            let _ = child.wait();
            return Err(error);
        }
    }
    child.wait().map(|_| ())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn child_owns_separate_group() {
        let child = spawn_group(Command::new("sh").args(["-c", "sleep 20 & wait"])).unwrap();
        let pid = child.id() as libc::pid_t;
        assert_eq!(unsafe { libc::getpgid(pid) }, pid);
        terminate(child).unwrap();
        assert_eq!(unsafe { libc::getpgid(pid) }, -1);
    }
}
