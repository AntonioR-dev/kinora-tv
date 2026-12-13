# Setting up your Windows PC and Fire TV Stick

Menu names can differ slightly between Windows versions and languages. The names below are the English ones.

## Windows PC (SMB file sharing)

1. **Private network.** Settings > Network & Internet > your connection (Wi-Fi or Ethernet) > Properties > set the network profile type to **Private**.
2. **Sharing.** In Advanced sharing settings, turn on **Network discovery** and **File and printer sharing** for the Private network profile only.
3. **Dedicated user.** Create a local user, for example `firetv`, with a password: Settings > Accounts > Other users (or Family & other users) > Add account > "I don't have this person's sign-in information" > "Add a user without a Microsoft account".
   - This way you do not store your Microsoft account password on the stick. A Windows PIN does not work for SMB.
4. **Folder.** Right-click the folder with your videos > Properties > Sharing > **Advanced Sharing**. Tick "Share this folder" and give it a name (for example `Video`). Under Permissions, remove `Everyone` and add only `firetv` with **Read**. On the Security tab, check that `firetv` can read the folder.
5. **What not to turn on:** SMB 1.0 and guest access (the app's *Sign in as guest* option is meant for NAS devices; on Windows keep using the dedicated user). Leave SMB signing enabled. You do not need to remember a path: the app lists the shares of the PC and you choose the folder in its explorer.
6. **Name and address.** In Command Prompt run `hostname` and `ipconfig`. It is a good idea to give the PC a fixed IP address in your router (a DHCP reservation).
7. **Sleep.** If the PC goes to sleep, your library cannot be reached.

Write down: your Windows version (run `winver`), the PC's IP address and the share name. **Do not send the password in a chat or message**: you will type it only into the app on the TV.

## How to organize your files

This helps the app recognize movies and TV shows automatically.

```
Video/
  Movies/
    Movie Title (2021)/
      Movie Title (2021).mkv
      Movie Title (2021).en.srt
  TV Shows/
    Show Name/
      Season 01/
        Show Name S01E01.mkv
        Show Name S01E02.mkv
```

You do not need to reorganize everything at once: titles that are not recognized can be corrected later from within the app (a planned feature).

## Fire TV Stick (Fire OS 7), to install the app from a computer

1. Settings > My Fire TV > **About**: note the model name.
2. If **Developer Options** does not appear under "My Fire TV", go to About and select the device name 7 times.
3. In Developer Options, turn on **ADB Debugging** and installing apps from unknown sources.
4. The IP address is under About > Network. Your computer and the stick must be on the same network.
5. The first time you connect, the TV shows a request to authorize the computer: accept it.

When you are not developing, it is a good idea to turn ADB Debugging off.
