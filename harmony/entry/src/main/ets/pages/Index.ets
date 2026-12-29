import { webview } from '@kit.ArkWeb';
import { http, connection } from '@kit.NetworkKit';
import { preferences } from '@kit.ArkData';
import { picker } from '@kit.CoreFileKit';

const PORT: number = 8080;

@Entry
@Component
struct Index {
  controller: webview.WebviewController = new webview.WebviewController();
  @State phase: string = 'scan';
  @State msg: string = '正在搜索局域网里的电视盒子…';
  @State tip: string = '';
  @State target: string = '';
  @State hits: Array<string> = [];
  @State manual: boolean = false;
  @State input: string = '';

  aboutToAppear(): void {
    this.boot();
  }

  async boot(): Promise<void> {
    const saved = await this.loadSaved();
    this.input = saved.length > 0 ? saved.replace('http://', '') : '';
    if (saved.length > 0) {
      this.target = saved;
      this.phase = 'web';
      return;
    }
    await this.startScan();
  }

  async loadSaved(): Promise<string> {
    try {
      const ctx = getContext(this);
      const p = await preferences.getPreferences(ctx, 'cfg');
      const v = await p.get('url', '');
      return v as string;
    } catch (e) {
      return '';
    }
  }

  async saveUrl(u: string): Promise<void> {
    try {
      const ctx = getContext(this);
      const p = await preferences.getPreferences(ctx, 'cfg');
      await p.put('url', u);
      await p.flush();
    } catch (e) {
    }
  }

  async localPrefix(): Promise<string> {
    try {
      const net = await connection.getDefaultNet();
      const props = await connection.getConnectionProperties(net);
      const addrs = props.linkAddresses;
      for (let i = 0; i < addrs.length; i++) {
        const a: string = addrs[i].address.address;
        if (a.indexOf(':') < 0 && a.indexOf('.') > 0 && !a.startsWith('127.')) {
          return a.substring(0, a.lastIndexOf('.') + 1);
        }
      }
    } catch (e) {
    }
    return '';
  }

  probe(ip: string): Promise<boolean> {
    return new Promise<boolean>((resolve: (v: boolean) => void) => {
      let doneFlag: boolean = false;
      const req = http.createHttp();
      const finish = (ok: boolean) => {
        if (doneFlag) {
          return;
        }
        doneFlag = true;
        try {
          req.destroy();
        } catch (e) {
        }
        resolve(ok);
      };
      const timer = setTimeout(() => {
        finish(false);
      }, 1100);
      req.request('http://' + ip + ':' + PORT + '/status', {
        method: http.RequestMethod.GET,
        connectTimeout: 600,
        readTimeout: 900
      }).then((res: http.HttpResponse) => {
        clearTimeout(timer);
        finish(res.responseCode === 200);
      }).catch((err: Error) => {
        clearTimeout(timer);
        finish(false);
      });
    });
  }

  async startScan(): Promise<void> {
    this.phase = 'scan';
    this.manual = false;
    this.hits = [];
    this.tip = '';
    this.msg = '正在搜索局域网里的电视盒子…';
    const prefix = await this.localPrefix();
    if (prefix.length === 0) {
      this.msg = '没拿到本机网络地址';
      this.tip = '改成手动输入地址吧';
      this.manual = true;
      return;
    }
    const found: Array<string> = [];
    let batch: Array<Promise<boolean>> = [];
    for (let i = 1; i <= 254; i++) {
      const ip: string = prefix + i;
      batch.push(this.probe(ip).then((ok: boolean): boolean => {
        if (ok) {
          found.push(ip);
        }
        return ok;
      }));
      if (batch.length >= 24) {
        await Promise.all(batch);
        batch = [];
      }
    }
    if (batch.length > 0) {
      await Promise.all(batch);
    }
    if (found.length === 1) {
      this.connect(found[0]);
      return;
    }
    if (found.length === 0) {
      this.msg = '没搜到盒子';
      this.tip = '确认盒子开着、跟手机连同一个 WiFi；也可以手动输入地址';
      this.manual = true;
      return;
    }
    for (let i = 1; i < found.length; i++) {
      const v: string = found[i];
      let j: number = i - 1;
      while (j >= 0 && this.lastSeg(found[j]) > this.lastSeg(v)) {
        found[j + 1] = found[j];
        j--;
      }
      found[j + 1] = v;
    }
    this.hits = found;
    this.msg = '搜到 ' + found.length + ' 台，点一台连上';
  }

  lastSeg(ip: string): number {
    const s: string = ip.substring(ip.lastIndexOf('.') + 1);
    const n: number = parseInt(s);
    return isNaN(n) ? 0 : n;
  }

  connect(ip: string): void {
    const v: string = ip.indexOf(':') >= 0 ? ip : ip + ':' + PORT;
    const url: string = v.startsWith('http') ? v : 'http://' + v;
    this.target = url;
    this.phase = 'web';
    this.saveUrl(url);
  }

  connectManual(): void {
    const v: string = this.input.trim();
    if (v.length === 0) {
      this.tip = '填个地址吧，比如 192.168.1.100:8080';
      this.manual = true;
      return;
    }
    this.connect(v);
  }

  build() {
    Stack() {
      if (this.phase === 'web') {
        Web({ src: this.target, controller: this.controller })
          .javaScriptAccess(true)
          .domStorageAccess(true)
          .fileAccess(true)
          .imageAccess(true)
          .mixedMode(MixedMode.All)
          .width('100%')
          .height('100%')
          .onErrorReceive((event) => {
            if (event && event.request && event.request.isMainFrame()) {
              this.msg = '连不上 ' + this.target;
              this.tip = '重新搜索中…';
              this.startScan();
            }
          })
          .onShowFileSelector((event) => {
            try {
              const ctx = getContext(this);
              const dp = new picker.DocumentViewPicker(ctx);
              dp.select({ maxSelectNumber: 1 }).then((uris: Array<string>) => {
                event.result.handleFileList(uris);
              }).catch((err: Error) => {
                event.result.handleFileList([]);
              });
            } catch (e) {
            }
            return true;
          })
      } else {
        this.scanView()
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#0B0E13')
  }

  @Builder
  scanView() {
    Column() {
      Text('手机遥控')
        .fontSize(22)
        .fontColor('#E8EDF5')
        .fontWeight(FontWeight.Bold)
      Text('手机只是遥控器，服务本身跑在电视盒子上')
        .fontSize(13)
        .fontColor('#8B97A8')
        .margin({ top: 8 })

      Column() {
        Row() {
          if (this.hits.length === 0 && !this.manual) {
            LoadingProgress()
              .width(18)
              .height(18)
              .color('#3B82F6')
          }
          Text(this.msg)
            .fontSize(14)
            .fontColor('#C7D2E0')
            .margin({ left: 8 })
            .layoutWeight(1)
        }
        .width('100%')
        .alignItems(VerticalAlign.Center)

        ForEach(this.hits, (ip: string) => {
          Button() {
            Row() {
              Text(ip)
                .fontSize(14)
                .fontColor('#E8EDF5')
              Text(':8080')
                .fontSize(12)
                .fontColor('#6F7C8D')
                .margin({ left: 6 })
            }
          }
          .type(ButtonType.Normal)
          .width('100%')
          .height(46)
          .backgroundColor('#1A2230')
          .borderRadius(10)
          .margin({ top: 8 })
          .onClick(() => {
            this.connect(ip);
          })
        }, (ip: string) => ip)

        if (this.tip.length > 0) {
          Text(this.tip)
            .fontSize(12)
            .fontColor('#7CC4FF')
            .width('100%')
            .margin({ top: 10 })
        }

        Text(this.manual ? '收起 ‹' : '手动输入地址 ›')
          .fontSize(13)
          .fontColor('#7CC4FF')
          .margin({ top: 14 })
          .onClick(() => {
            this.manual = !this.manual;
          })

        if (this.manual) {
          TextInput({ text: this.input, placeholder: '192.168.1.100:8080' })
            .type(InputType.Normal)
            .height(46)
            .fontSize(15)
            .fontColor('#E8EDF5')
            .backgroundColor('#0B0E13')
            .borderRadius(10)
            .margin({ top: 10 })
            .onChange((v: string) => {
              this.input = v;
            })
          Button('连接')
            .width('100%')
            .height(46)
            .fontSize(15)
            .backgroundColor('#2563EB')
            .borderRadius(10)
            .margin({ top: 10 })
            .onClick(() => {
              this.connectManual();
            })
        }
      }
      .width('100%')
      .padding(16)
      .backgroundColor('#141922')
      .borderRadius(14)
      .margin({ top: 18 })

      Text('盒子端要保持「手机遥控」在运行（它就是服务本身），手机和盒子连同一个 WiFi 才能用。')
        .fontSize(12)
        .fontColor('#55606F')
        .width('100%')
        .margin({ top: 16 })

      Blank()
    }
    .width('100%')
    .height('100%')
    .padding({ left: 16, right: 16, top: 46 })
    .alignItems(HorizontalAlign.Start)
  }
}
