FROM alpine:3.22
RUN apk add --no-cache samba python3 && adduser -D -H reader && (echo demo-pass-1; echo demo-pass-1) | smbpasswd -a -s reader
COPY smb.conf /etc/samba/smb.conf
RUN mkdir -p /films/Action "/films/Show 1/Season 1" /films/Private /outside && cd /films \
 && python3 -c "open('big.mkv','wb').write((bytes(range(251))*19921)[:5000000])" \
 && echo x > "Action/Film A (2019).mkv" && echo x > "Show 1/Season 1/S01E01.mkv" && echo x > "Why Ünï #1 100%.mkv" \
 && echo secret > /outside/secret.mkv && ln -s /outside Action/out && chmod 700 Private
ENTRYPOINT ["sh", "-c", "sed -i \"s/^#extra/$0/\" /etc/samba/smb.conf; [ \"$0\" = 'server max protocol = NT1' ] && sed -i 's/SMB2_02/NT1/' /etc/samba/smb.conf; exec smbd --foreground --no-process-group --debug-stdout"]
